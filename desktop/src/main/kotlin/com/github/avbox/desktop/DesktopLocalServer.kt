package com.github.avbox.desktop

import com.github.avbox.osc.util.AppLog
import java.io.File

/**
 * 常驻本地服务（默认 `127.0.0.1:9978`），三类路由共用同一个端口：
 *
 * - `/cache?do=get|set|del`：源脚本的 KV 缓存；
 * - `/proxy?...`：源脚本的转发代理（jar / py 源用）；
 * - `/file/<相对路径>`：静态文件服务，对齐手机端 TVBox 的本地文件服务；
 *   源配置里写死的 `http://127.0.0.1:9978/file/TVBox/bili_cookie.txt` 就走这条。
 *
 * 9978 是手机端的约定端口，源配置直接写死在 ext 里，所以必须在启动时就起来，
 * 不能等 python 桥按需创建（那之前所有 `127.0.0.1:9978` 请求都是连不上）。
 */
object DesktopLocalServer {

    @Volatile
    private var instance: DesktopCacheServer? = null

    /** 幂等：重复调用返回同一个实例（web 进程内只能有一个 9978）。 */
    fun ensure(cacheRoot: File, fileRoot: File): DesktopCacheServer {
        instance?.let { return it }
        synchronized(this) {
            instance?.let { return it }
            val server = DesktopCacheServer(cacheRoot, fileRoot = fileRoot).also { it.shared = true }
            val port = server.start()
            com.github.avbox.desktop.data.DesktopPanStream.attach(server)
            // `/proxy?do=…` 默认交给 spider.jar（对齐手机端 ProxyEntry.proxyLocal）：
            // do=ck 让 Proxy.getUrl() 探到 9978，其余 do 由 jar 的 Proxy.proxy 原生分发。
            server.jarProxy = { params -> com.github.avbox.desktop.jarhost.DesktopJarHost.proxy(params) }
            AppLog.i("echo-desktop local server port=" + port + " fileRoot=" + fileRoot.absolutePath)
            instance = server
            return server
        }
    }

    fun current(): DesktopCacheServer? = instance

    /** 本地文件服务根地址（`http://127.0.0.1:9978/file`），服务未起时为 null。 */
    fun fileBaseUrl(): String? = instance?.fileBaseUrl()

    /**
     * 文件服务根目录：默认 `<数据目录>/file`（对应源里的 `/file/TVBox/bili_cookie.txt`
     * → `<数据目录>/file/TVBox/bili_cookie.txt`）。
     *
     * 手机端的这个目录常在 `/sdcard/TVBox`，桌面想直接复用手机那套文件时，
     * 可以设环境变量 `AVBOX_FILE_ROOT=D:\TVBox` 指过去。
     */
    fun defaultFileRoot(dataRoot: File): File {
        val override = System.getenv("AVBOX_FILE_ROOT")?.trim().orEmpty()
        return if (override.isNotEmpty()) File(override) else File(dataRoot, "file")
    }
}
