package com.github.avbox.desktop.data

import android.os.Environment
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.github.avbox.osc.util.AppLog
import java.io.File
import java.net.CookieHandler
import java.net.URI

/**
 * 桌面端网盘登录：把浏览器登录后的 Cookie 落进 jar 爬虫读取的文件。
 *
 * jar 里的 `PanQuark` / `PanUC` / `PanBaidu` 都通过 `merge.m.k.b("/xxx.txt")` 取文件：
 * 根目录是 `Environment.getExternalStorageDirectory()/TVBox`，内容是**同一个格式**
 * `{"cookie":"__puus=...; b-user-id=..."}`（jar 侧用 `r("cookie")` 读 key）；
 * 每次调用都重新读文件，所以登录后重新拉一次分类即可生效，不需要重启。
 *
 * 阿里/天翼/123/迅雷/光鸭 的文件不是 Cookie：`/aliyun.txt` 是 jar 用 Gson 序列化的
 * token bean、`/cloud189.txt` 还要 sessionKey/accessToken 等（都是网页登录拿不到的字段），
 * 这些只能用手机端配置中心那套 Android 流程产生，桌面端未做。
 */
object DesktopPanLogin {

    /** 一个可登录的网盘。 */
    data class Target(
        val id: String,
        val name: String,
        val loginUrl: String,
        val cookieUrl: String,
        val fileName: String,
        /** 登录态才出现的 Cookie 名，用来判断能否保存。 */
        val loginKeys: List<String>,
    )

    val targets: List<Target> = listOf(
        Target(
            id = "quark",
            name = "夸克网盘",
            loginUrl = "https://pan.quark.cn/",
            cookieUrl = "https://pan.quark.cn/",
            fileName = "quark_cookie.txt",
            // 注意：匿名访客也会带 ctoken / b-user-id，只有登录后才出现 __puus / __pus，
            // 判据必须只认这两个，否则一进页面就被当成「已登录」自动存一份无效 Cookie。
            loginKeys = listOf("__puus", "__pus"),
        ),
        Target(
            id = "uc",
            name = "UC 网盘",
            loginUrl = "https://drive.uc.cn/",
            cookieUrl = "https://drive.uc.cn/",
            fileName = "uc_cookie.txt",
            loginKeys = listOf("__puus", "__pus"),
        ),
        Target(
            id = "baidu",
            name = "百度网盘",
            loginUrl = "https://pan.baidu.com/",
            cookieUrl = "https://pan.baidu.com/",
            // jar: merge.b.j 读 /baidu.txt 的 "cookie" 字段（与夸克同一格式）
            fileName = "baidu.txt",
            // 未登录只有 BAIDUID；登录后才有 BDUSS / STOKEN
            loginKeys = listOf("BDUSS", "STOKEN"),
        ),
    )

    fun target(id: String): Target? = targets.firstOrNull { it.id == id }

    /** 仅供单测重定向根目录；生产环境始终走 jar 同款 `Environment` 路径。 */
    @Volatile
    internal var overrideRoot: File? = null

    /** jar 的根目录（`Environment` 桩与 jar 走同一个实现，不能自己拼路径）。 */
    fun dataRoot(): File =
        (overrideRoot ?: File(Environment.getExternalStorageDirectory(), "TVBox")).apply { mkdirs() }

    fun cookieFile(target: Target): File = File(dataRoot(), target.fileName)

    /** 已保存的 Cookie；空字符串表示未登录。 */
    fun savedCookie(target: Target): String {
        val file = cookieFile(target)
        if (!file.isFile) return ""
        return runCatching {
            JsonParser.parseString(file.readText()).asJsonObject.get("cookie")?.asString.orEmpty()
        }.getOrDefault("")
    }

    fun isLoggedIn(target: Target): Boolean = savedCookie(target).isNotBlank()

    /** 写入 Cookie（`{"cookie":"k=v; k2=v2"}`，与 jar 读取的字段一致）。 */
    fun save(target: Target, cookie: String): Boolean {
        val value = cookie.trim()
        if (value.isEmpty()) return false
        return runCatching {
            val json = JsonObject().apply { addProperty("cookie", value) }
            val file = cookieFile(target)
            val tmp = File(file.absolutePath + ".tmp")
            tmp.writeText(json.toString())
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
            AppLog.i("echo-desktop pan login saved " + target.fileName + " " + value.length + "B")
            true
        }.getOrElse {
            AppLog.e("echo-desktop pan login save failed: " + it.message)
            false
        }
    }

    fun clear(target: Target): Boolean = runCatching { cookieFile(target).delete() }.getOrDefault(false)

    /**
     * 从 JavaFX WebView 的 Cookie 存储里取 Cookie 串。
     *
     * JavaFX 的 `WebEngine` 初始化后会把内部 `CookieManager`（`CookieHandler` 子类）
     * 设为全局默认，`get(uri, emptyMap())` 就能拿到包含 HttpOnly 的完整 Cookie 头。
     */
    fun webViewCookie(url: String): String {
        val handler = CookieHandler.getDefault() ?: return ""
        return runCatching {
            val headers: Map<String, List<String>> = handler.get(URI.create(url), emptyMap())
            headers.entries.firstOrNull { it.key.equals("Cookie", ignoreCase = true) }
                ?.value?.firstOrNull().orEmpty()
        }.getOrDefault("")
    }

    /** Cookie 里是否已经带上登录态（[Target.loginKeys] 命中任意一个即可）。 */
    fun looksLoggedIn(target: Target, cookie: String): Boolean {
        if (cookie.isBlank()) return false
        val names = cookie.split(';').mapNotNull { part ->
            val index = part.indexOf('=')
            if (index > 0) part.substring(0, index).trim() else null
        }
        return target.loginKeys.any { it in names }
    }
}
