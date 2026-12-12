package com.github.avbox.desktop.jarhost

import android.app.Application
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.util.AppLog
import com.github.catvod.crawler.Spider
import com.github.catvod.crawler.SpiderApi
import com.googlecode.d2j.dex.Dex2jar
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URI
import java.net.URL
import java.net.URLClassLoader
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * 桌面端 type=3 动态 jar 加载器。
 *
 * 安卓爬虫 jar 里是 `classes.dex`，JVM 不能直接加载。这里用 dex2jar 把 dex 翻成
 * 普通 class，再用独立的 [URLClassLoader] 加载；宿主面
 * （`com.github.catvod.crawler.Spider` 等）由本模块的 Java 桩提供。
 *
 * 只支持“纯 HTTP + JSON”的 jar：依赖 WebView / Android UI 的爬虫在桌面上仍不可用。
 */
class DesktopJarSpiderLoader(
    /** 配置地址：用于把 `./jar/x.jar` 这类**相对** jar 路径解析成绝对地址。 */
    private val baseUrl: () -> String = { "" },
) {

    private val root = File(System.getProperty("user.home"), ".avbox/jar")
    private val appContext: Application by lazy {
        Application(File(System.getProperty("user.home"), ".avbox/android")).also { it.onCreate() }
    }
    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }
    private val spiders = ConcurrentHashMap<String, Spider>()
    private val loaders = ConcurrentHashMap<String, ClassLoader>()
    private val locks = ConcurrentHashMap<String, Any>()
    private val loaderLocks = ConcurrentHashMap<String, Any>()

    /** `siteKey → jarKey(md5)`：对齐手机端 `JarLoader.siteJarKeys`，供 `/proxy` 按站点找 jar。 */
    private val siteJarKeys = ConcurrentHashMap<String, String>()

    /** 最近一次用到的 jarKey：对齐手机端 `JarLoader.recent`。 */
    @Volatile
    private var recentJarKey: String = ""

    fun supports(source: SourceBean, fallbackJar: String = ""): Boolean {
        if (source.type != 3) return false
        val api = source.api ?: return false
        val jar = source.jar?.takeIf { it.isNotBlank() } ?: fallbackJar
        if (jar.isBlank() || api.isBlank()) return false
        return !api.endsWith(".js", true) && !api.endsWith(".py", true)
    }

    /**
     * 取（或创建）某个源的 spider 实例。
     *
     * 与手机端 `JarLoader.getSpider` 的顺序一致：`initApi` 在 `init` 之前。
     * 失败时抛异常，由 [com.github.avbox.desktop.data.DesktopSourceClient] 转成可展示的错误。
     */
    fun getSpider(source: SourceBean, fallbackJar: String = ""): Spider {
        val jar = source.jar?.takeIf { it.isNotBlank() } ?: fallbackJar
        if (jar.isBlank()) throw IllegalStateException("该源未配置 jar，配置顶层也没有 spider")
        val cacheKey = jar + "|" + source.api.orEmpty() + "|" +
            source.key.orEmpty() + "|" + source.ext.orEmpty()
        spiders[cacheKey]?.let { return it }
        val lock = locks.computeIfAbsent(cacheKey) { Any() }
        synchronized(lock) {
            spiders[cacheKey]?.let { return it }
            var step = "start"
            try {
                // jar 里常见 `AES/.../PKCS7Padding`：桌面 JDK 只有 PKCS5，先补上 BC 兼容层
                step = "crypto"
                AndroidCryptoCompat.install()
                step = "loader"
                val loader = loaderFor(source, jar)
                val name = className(source.api.orEmpty())
                step = "loadClass($name)"
                val spiderClass = loader.loadClass("com.github.catvod.spider.$name")
                step = "newInstance"
                val spider = spiderClass.getDeclaredConstructor().newInstance() as Spider
                spider.siteKey = source.key.orEmpty()
                step = "initApi"
                spider.initApi(SpiderApi())
                step = "init"
                spider.init(appContext, source.ext.orEmpty())
                spiders[cacheKey] = spider
                if (source.key.orEmpty().isNotEmpty()) siteJarKeys[source.key.orEmpty()] = md5(jar)
                AppLog.i("desktop jar spider ready key=" + source.key + " api=" + source.api)
                return spider
            } catch (t: Throwable) {
                val cause = t.message ?: t.javaClass.simpleName
                val frames = t.stackTrace
                AppLog.e(
                    "JarLoader",
                    "spider failed key=" + source.key + " api=" + source.api + " step=" + step +
                        " cause=" + t.javaClass.name + " frames=" + frames.size + "\n" +
                        frames.take(20).joinToString("\n") { "    at " + it },
                )
                throw IllegalStateException(
                    "动态 jar 加载失败：" + cause + "（jar 可能不完整，或依赖 WebView/Android UI）",
                    t,
                )
            }
        }
    }

    /**
     * 取某个源所用 jar 的类加载器（已 dex2jar + 已 `Init.init`）。
     *
     * 用于直接调用 jar 内部的工具方法：例如网盘播放时 jar 会把地址生成为
     * `http://127.0.0.1:-1/proxy?do=pan…`（手机端由 App 的代理服务实现），
     * 桌面端没有这个服务，就调 jar 自己的 `merge.F.a.c(…)` 拿真实直链。
     */
    fun classLoaderFor(source: SourceBean, fallbackJar: String = ""): ClassLoader {
        val jar = source.jar?.takeIf { it.isNotBlank() } ?: fallbackJar
        if (jar.isBlank()) throw IllegalStateException("该源未配置 jar，配置顶层也没有 spider")
        return loaderForJar(jar)
    }

    /**
     * 调 jar 里 `com.github.catvod.spider.Proxy.proxy(Map)`。
     *
     * 手机端的 `/proxy?do=…` 由这份 jar 分发（`Proxy` 内部按 `do` 转给
     * `Danmu.AppDanmu` / `Danmaku` / `Danmu` 等），桌面端没有等价的代理服务，
     * 只能直接调它拿 `[status, mime, body, headers]`。
     *
     * 入参里不接受 `siteKey`（那是宿主找站点 jar 用的键，jar 不认且会干扰），
     * 调用前先摘掉——与手机端 `ProxyEntry.proxyDanmakuByJar` 一致。
     */
    fun proxyInvoke(jarRaw: String, params: Map<String, String>): Array<Any?>? {
        if (jarRaw.isBlank()) return null
        val loader = runCatching { loaderForJar(jarRaw) }.getOrElse {
            AppLog.e("JarLoader", "proxyInvoke load failed: " + it.message)
            return null
        }
        return invokeProxy(loader, params)
    }

    /**
     * 按「站点 → 最近 → 全部已加载 jar」的顺序找一份 jar 执行 `Proxy.proxy`。
     *
     * 与手机端 `JarLoader.proxyInvoke(params)` 完全同序：这是 `/proxy?do=…` 的通用入口，
     * 桌面端不再为每个 `do` 单写实现——`ck`/`acfun`/`biliys`/`kugou`/`hxq`/`czsp`/
     * `wallpaper`/`tzPic`/`xbpq`/`parseWeb`/`push` 全部由 jar 自己分发。
     */
    fun proxyInvoke(params: Map<String, String>): Array<Any?>? {
        val siteKey = params["siteKey"]
        if (!siteKey.isNullOrEmpty()) {
            siteJarKeys[siteKey]?.let { key ->
                loaders[key]?.let { loader ->
                    invokeProxy(loader, params)?.let { return it }
                }
            }
        }
        loaders[recentJarKey]?.let { loader ->
            invokeProxy(loader, params)?.let { return it }
        }
        for ((key, loader) in loaders) {
            if (key == recentJarKey) continue
            invokeProxy(loader, params)?.let { return it }
        }
        AppLog.i("JarLoader proxyInvoke miss do=" + params["do"] + " siteKey=" + siteKey + " jars=" + loaders.size)
        return null
    }

    /** 已加载的 jar 数量（0 表示还没碰过任何 jar，`/proxy` 需要先装全局 spider）。 */
    fun jarCount(): Int = loaders.size

    /** 预热一份 jar（幂等）：给 `/proxy` 用，py 源也要能调 jar 的原生能力。 */
    fun ensureJar(jarRaw: String) {
        if (jarRaw.isBlank()) return
        runCatching { loaderForJar(jarRaw) }
    }

    /** 反射取 jar 的 `Proxy.getUrl()`：`…:-1/proxy` 说明 9978 没探到（`do=ck` 没答 ok）。 */    fun proxyOriginUrl(): String? {
        val loader = loaders[recentJarKey] ?: return null
        val cls = runCatching { loader.loadClass("com.github.catvod.spider.Proxy") }.getOrNull() ?: return null
        return runCatching { cls.getMethod("getUrl").invoke(null) as? String }.getOrNull()
    }

    /** `Proxy.proxy(Map)` 的反射方法缓存：`/proxy` 会被频繁调用，别每次都扫方法表。 */
    private val proxyMethods = ConcurrentHashMap<ClassLoader, java.lang.reflect.Method>()

    /** 调一次 `Proxy.proxy(Map)`：摘掉 `siteKey`（jar 不认，只干扰）。 */
    private fun invokeProxy(loader: ClassLoader, params: Map<String, String>): Array<Any?>? {
        val method = proxyMethods[loader] ?: run {
            val cls = runCatching { loader.loadClass("com.github.catvod.spider.Proxy") }.getOrElse {
                AppLog.d("JarLoader", "proxyInvoke 无 Proxy 类: " + it.message)
                return null
            }
            val found = cls.methods.firstOrNull {
                it.name == "proxy" && it.parameterTypes.size == 1 && java.lang.reflect.Modifier.isStatic(it.modifiers)
            } ?: run {
                AppLog.e("JarLoader", "proxyInvoke Proxy.proxy 方法缺失")
                return null
            }
            proxyMethods[loader] = found
            found
        }
        val args = HashMap(params)
        args.remove("siteKey")
        return runCatching {
            @Suppress("UNCHECKED_CAST")
            method.invoke(null, args) as? Array<Any?>
        }.getOrElse { t ->
            val cause = t.cause ?: t
            AppLog.e("JarLoader", "proxyInvoke 调用失败: " + cause)
            null
        }
    }

    private fun loaderFor(source: SourceBean, spiderJar: String): ClassLoader = loaderForJar(spiderJar)

    private fun loaderForJar(spiderJar: String): ClassLoader {
        val jarKey = md5(spiderJar)
        loaders[jarKey]?.let { return it }
        val lock = loaderLocks.computeIfAbsent(jarKey) { Any() }
        synchronized(lock) {
            loaders[jarKey]?.let { return it }
            val jar = resolveJar(spiderJar)
            val classes = convertDex(jar)
            val urls: Array<URL> = if (classes.isEmpty()) {
                arrayOf(jar.toURI().toURL())
            } else {
                classes.map { it.toURI().toURL() }.toTypedArray()
            }
            val loader = SpiderClassLoader(urls, javaClass.classLoader)
            invokeInit(loader)
            loaders[jarKey] = loader
            recentJarKey = jarKey
            AppLog.i("desktop jar loaded " + spiderJar + " classes=" + urls.size)
            return loader
        }
    }

    /** jar 自带的 Init 优先（child-first）；没有时用宿主兜底 Init。 */
    private fun invokeInit(loader: ClassLoader) {
        try {
            val initClass = loader.loadClass("com.github.catvod.spider.Init")
            val method = initClass.getMethod("init", android.content.Context::class.java)
            method.invoke(null, appContext)
        } catch (t: Throwable) {
            AppLog.d("JarLoader", "desktop jar Init.init skipped: " + t.javaClass.simpleName + ":" + t.message)
        }
    }

    private fun resolveJar(raw: String): File {
        val (rawSource, rawMd5) = splitMd5(raw)
        val source = absolutize(rawSource)
        val expectedMd5 = if (rawMd5.startsWith("http", ignoreCase = true)) {
            readText(rawMd5).trim()
        } else {
            rawMd5
        }
        return when {
            source.startsWith("http", ignoreCase = true) -> {
                val file = cachedJar(source)
                if (file.isFile && file.length() > 0 && (expectedMd5.isBlank() || md5File(file).equals(expectedMd5, true))) {
                    file
                } else {
                    download(source, file)
                    file
                }
            }

            source.startsWith("file:", ignoreCase = true) -> localFile(source)
            source.startsWith("clan://", ignoreCase = true) -> {
                val file = cachedJar(source)
                download(clanToHttp(source), file)
                file
            }

            source.startsWith("assets", ignoreCase = true) ->
                throw UnsupportedOperationException("桌面端暂不支持 assets:// 形式的 jar")

            else -> File(source).also {
                if (!it.isFile) throw IllegalArgumentException("jar 不存在: " + it.absolutePath)
            }
        }
    }

    /**
     * 单个源可以在配置里写自己的 `jar`（如 `./jar/XBPQ.jar`），这是**相对配置地址**的路径。
     * 不解析就只有相对当前工作目录一条路（`desktop/.jar/XBPQ.jar`），必然「jar 不存在」。
     */
    private fun absolutize(path: String): String {
        if (path.isBlank()) return path
        if (path.startsWith("http", true) || path.startsWith("file:", true) ||
            path.startsWith("clan://", true) || path.startsWith("assets", true)
        ) {
            return path
        }
        if (path.startsWith("/") || Regex("^[A-Za-z]:[\\\\/]").containsMatchIn(path)) return path
        val base = baseUrl().trim()
        if (base.isEmpty()) return path
        return if (base.startsWith("http", true)) {
            com.github.avbox.osc.util.UriUtils.resolve(base, path)
        } else {
            File(File(base).parentFile, path.removePrefix("./")).absolutePath
        }
    }

    private fun cachedJar(source: String): File {
        val file = File(root, md5(source) + ".jar")
        file.parentFile?.mkdirs()
        return file
    }

    private fun localFile(source: String): File = try {
        File(URI(source))
    } catch (t: Throwable) {
        File(source.removePrefix("file://").removePrefix("file:"))
    }

    private fun download(url: String, target: File) {
        target.parentFile?.mkdirs()
        val tmp = File(target.absolutePath + ".tmp")
        http.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("jar 下载失败 HTTP " + response.code)
            val body = response.body ?: throw IllegalStateException("jar 下载失败：响应为空")
            tmp.outputStream().use { out -> body.byteStream().use { input -> input.copyTo(out) } }
        }
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
        AppLog.i("desktop jar downloaded " + target.name + " " + target.length() + " bytes")
    }

    private fun readText(url: String): String =
        http.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("md5 获取失败 HTTP " + response.code)
            response.body?.string().orEmpty()
        }

    private fun clanToHttp(url: String): String {
        if (url.startsWith("clan://localhost/", ignoreCase = true)) {
            return url.replaceFirst("clan://localhost/", "http://127.0.0.1/file/")
        }
        val text = url.substring(7)
        val index = text.indexOf('/')
        return if (index > 0) "http://" + text.substring(0, index) + "/file/" + text.substring(index + 1) else url
    }

    /** 把 jar 里的 classes*.dex 翻成 class jar；没有 dex 时返回空列表（按普通 jar 加载）。 */
    private fun convertDex(jar: File): List<File> {
        val entries = mutableListOf<ZipEntry>()
        ZipFile(jar).use { zip ->
            val iterator = zip.entries()
            while (iterator.hasMoreElements()) {
                val entry = iterator.nextElement()
                if (entry.name.matches(Regex("classes\\d*\\.dex"))) entries += entry
            }
            if (entries.isEmpty()) return emptyList()
            entries.sortBy { it.name }
            val outDir = File(root, "dex").apply { mkdirs() }
            return entries.mapIndexed { index, entry ->
                val out = File(outDir, md5(jar.absolutePath + "|" + entry.name + "|" + entry.size + "|" + jar.lastModified()) + "-" + index + ".jar")
                if (!out.isFile || out.length() == 0L) {
                    val bytes = zip.getInputStream(entry).use { it.readBytes() }
                    val tmp = File(out.absolutePath + ".tmp")
                    Dex2jar.from(bytes).skipDebug().to(tmp.toPath())
                    if (!tmp.renameTo(out)) {
                        tmp.copyTo(out, overwrite = true)
                        tmp.delete()
                    }
                }
                out
            }
        }
    }

    private fun className(api: String): String {
        val clean = api.substringBefore(';').substringBefore('?')
        return if (clean.contains("csp_")) clean.substringAfter("csp_") else clean.substringAfterLast('/')
    }

    private fun splitMd5(raw: String): Pair<String, String> {
        val parts = raw.split(";md5;")
        return if (parts.size > 1) parts[0] to parts[1].trim() else raw to ""
    }

    private fun md5(text: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun md5File(file: File): String {
        val digest = MessageDigest.getInstance("MD5")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** jar 内的 Init/Proxy 优先，其余全部父加载器优先（宿主类由桌面端提供）。 */
    private class SpiderClassLoader(urls: Array<URL>, parent: ClassLoader) : URLClassLoader(urls, parent) {
        override fun loadClass(name: String, resolve: Boolean): Class<*> {
            synchronized(getClassLoadingLock(name)) {
                if (name == "com.github.catvod.spider.Init" || name == "com.github.catvod.spider.Proxy") {
                    // 这两个类走 child-first，但必须先查 JVM 的已加载缓存：
                    // `/proxy?do=…` 会反复调，直接 findClass 会 defineClass 第二次 →
                    // LinkageError「attempted duplicate class definition」。
                    findLoadedClass(name)?.let { return it }
                    try {
                        return findClass(name)
                    } catch (_: ClassNotFoundException) {
                    }
                }
                return super.loadClass(name, resolve)
            }
        }

        /**
         * 自定义 findClass：dex2jar 的「merge 系」转译缺陷靠 [JarBytecodeFixer] 在 defineClass
         * 之前就地修掉（详见该类的注释）。修不了的原样加载，不影响正常类。
         */
        override fun findClass(name: String): Class<*> {
            val resource = name.replace('.', '/') + ".class"
            val url = findResource(resource) ?: throw ClassNotFoundException(name)
            val bytes = url.openStream().use { it.readBytes() }
            val fixed = if (name.startsWith("com.github.catvod.spider.")) {
                JarBytecodeFixer.fix(name, bytes)
            } else {
                bytes
            }
            return defineClass(name, fixed, 0, fixed.size)
        }
    }
}

/**
 * 进程内唯一的 jar 加载器，对齐手机端 `ApiConfig.jarLoader` 的单例语义。
 *
 * `/proxy?do=…` 的请求来自播放器（mpv）或源脚本，拿不到创建它的那个
 * [com.github.avbox.desktop.data.DesktopSourceClient]，所以 `siteJarKeys` / `recent`
 * 必须挂在全局实例上，否则跨页面就找不到 jar（表现 `do=kugou` 之类一律 404）。
 */
object DesktopJarHost {

    @Volatile
    private var instance: DesktopJarSpiderLoader? = null

    /** 配置顶层 `spider`（全局 jar）：py 源也会用它跑 `/proxy?do=appdanmu…`。 */
    @Volatile
    private var globalJar: String = ""

    fun setGlobalJar(jar: String) {
        if (jar.isNotBlank()) globalJar = jar
    }

    /** 首次调用创建，之后复用；`configUrl` 只有第一次生效（各页面指向同一份配置地址）。 */
    fun shared(configUrl: () -> String): DesktopJarSpiderLoader {
        instance?.let { return it }
        synchronized(this) {
            instance?.let { return it }
            return DesktopJarSpiderLoader(configUrl).also { instance = it }
        }
    }

    fun current(): DesktopJarSpiderLoader? = instance

    /**
     * 调 jar 的 `Proxy.proxy`（`/proxy` 的通用入口）。未加载过 jar 时返回 null。
     *
     * 一个 jar 都没加载时先把配置顶层的 `spider` 装上：py 源从不碰 jar，
     * 但它的弹幕/图片/网盘地址依然要交给 jar 原生实现（手机端 `JarLoader` 也是这样预置的）。
     */
    fun proxy(params: Map<String, String>): Array<Any?>? {
        val loader = instance ?: return null
        if (loader.jarCount() == 0 && globalJar.isNotBlank()) {
            runCatching { loader.ensureJar(globalJar) }
                .onFailure { AppLog.e("JarLoader global spider 预热失败: " + it.message) }
        }
        return loader.proxyInvoke(params)
    }

    /** jar 认到的本地代理地址（`http://127.0.0.1:9978/proxy`）；`-1` 说明探测没通。 */
    fun proxyUrl(): String? = instance?.proxyOriginUrl()
}
