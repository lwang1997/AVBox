package com.github.avbox.desktop.data

import android.os.Environment
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.github.avbox.osc.api.ConfigFetcher
import com.github.avbox.osc.util.AppLog
import java.io.File
import java.net.CookieHandler
import java.net.URI

/**
 * 桌面端网盘登录：把浏览器登录后的 Cookie 落进 jar 爬虫读取的文件。
 *
 * jar 里的 `PanQuark` / `PanUC` / `PanBaidu` 都通过 `merge.m.k.b("/xxx.txt")` 取文件：
 * 根目录是 `Environment.getExternalStorageDirectory()/TVBox`；
 * 每次调用都重新读文件，所以登录后重新拉一次分类即可生效，不需要重启。
 *
 * **凭证格式不是只有 Cookie**：夸克 / UC 的文件被 jar 反序列化成 `merge.i.d`
 * （字段 `cookie` / `nickname` / `member_type`），它的「已登录」判据是
 * `MergeId.d()`：**三个字段都非空**才成立。只写 `{"cookie":…}` 会被当成未登录，
 * 播放时直接返回「还未登录夸克账号,请前往【配置中心】登录」。
 * 所以保存时要拿 Cookie 去查一次账号接口，把昵称与会员类型一并写进去，
 * 与手机端配置中心登录后落盘的内容一致（见 [fetchAccount]）。百度只要 `cookie`。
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
        /**
         * jar 凭证里除了 Cookie 还要求昵称/会员类型（夸克、UC）。为空表示只要 Cookie（百度）。
         * 对应 `merge.i.d` 的 `nickname` + `member_type`：缺任一个 jar 就判「未登录」。
         */
        val memberApi: MemberApi? = null,
    )

    /** 账号接口：member 拿会员类型，info 拿昵称（与 jar 登录时调的两个接口完全一致）。 */
    data class MemberApi(val memberUrl: String, val infoUrl: String)

    /** 账号信息，写入 jar 凭证文件的 `nickname` / `member_type`。 */
    data class Account(val nickname: String, val memberType: String)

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
            memberApi = MemberApi(
                "https://drive-pc.quark.cn/1/clouddrive/member" +
                    "?pr=ucpro&fr=pc&uc_param_str=&fetch_subscribe=true&_ch=home&fetch_identity=true",
                "https://pan.quark.cn/account/info?fr=pc&platform=pc",
            ),
        ),
        Target(
            id = "uc",
            name = "UC 网盘",
            loginUrl = "https://drive.uc.cn/",
            cookieUrl = "https://drive.uc.cn/",
            fileName = "uc_cookie.txt",
            loginKeys = listOf("__puus", "__pus"),
            memberApi = MemberApi(
                "https://pc-api.uc.cn/1/clouddrive/member?pr=UCBrowser&fr=pc",
                "https://drive.uc.cn/account/info?fr=pc&platform=pc",
            ),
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

    /** jar 的账号接口 UA：与 jar 自己登录时用的 Chrome UA 一致，避免被风控拦。 */
    private const val PAN_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/158.0.0.0 Safari/537.36"

    fun target(id: String): Target? = targets.firstOrNull { it.id == id }

    /** 仅供单测重定向根目录；生产环境始终走 jar 同款 `Environment` 路径。 */
    @Volatile
    internal var overrideRoot: File? = null

    /** jar 的根目录（`Environment` 桩与 jar 走同一个实现，不能自己拼路径）。 */
    fun dataRoot(): File =
        (overrideRoot ?: File(Environment.getExternalStorageDirectory(), "TVBox")).apply { mkdirs() }

    fun cookieFile(target: Target): File = File(dataRoot(), target.fileName)

    /** 已保存的 Cookie；空字符串表示未登录。 */
    fun savedCookie(target: Target): String = readField(target, "cookie")

    private fun readField(target: Target, key: String): String {
        val file = cookieFile(target)
        if (!file.isFile) return ""
        return runCatching {
            JsonParser.parseString(file.readText()).asJsonObject.get(key)?.asString.orEmpty()
        }.getOrDefault("")
    }

    /** 已保存文件里的账号信息（百度没有这两个字段，返回 null）。 */
    fun savedAccount(target: Target): Account? {
        if (target.memberApi == null) return null
        val nickname = readField(target, "nickname")
        val memberType = readField(target, "member_type")
        if (nickname.isBlank() || memberType.isBlank()) return null
        return Account(nickname, memberType)
    }

    fun isLoggedIn(target: Target): Boolean = savedCookie(target).isNotBlank()

    /**
     * 文件里只有 Cookie、缺 `nickname` / `member_type`（v1.5.1 及更早版本写出来的就是这样）。
     * 这类文件在 jar 眼里等于「未登录」，播放会直接报「还未登录 XX 账号」。
     */
    fun needsRepair(target: Target): Boolean {
        if (target.memberApi == null) return false
        if (savedCookie(target).isBlank()) return false
        return savedAccount(target) == null
    }

    /**
     * 查账号信息：`member` 拿会员类型，`info` 拿昵称。
     *
     * 返回 null 表示 Cookie 没登录态 / 已失效 / 网络异常 —— 调用方应视为「还没登录完成」。
     * 两个接口都是 jar 登录时用的同一个地址，判据也照抄（`status == "200"`、`success == true`）。
     */
    fun fetchAccount(target: Target, cookie: String): Account? {
        val api = target.memberApi ?: return null
        if (cookie.isBlank()) return null
        val headers = mapOf("Cookie" to cookie)
        val memberOk = runCatching {
            val member = JsonParser.parseString(
                ConfigFetcher.fetchText(api.memberUrl, PAN_UA, headers),
            ).asJsonObject
            val status = runCatching { member.get("status")?.asString }.getOrNull().orEmpty()
            if (status != "200") {
                AppLog.i("echo-desktop pan account " + target.id + " member status=" + status)
                return null
            }
            runCatching {
                member.getAsJsonObject("data")?.get("member_type")?.asString.orEmpty()
            }.getOrDefault("")
        }.getOrElse {
            AppLog.i("echo-desktop pan account " + target.id + " member failed: " + it.message)
            return null
        }
        if (memberOk.isBlank()) return null
        val nickname = runCatching {
            val info = JsonParser.parseString(
                ConfigFetcher.fetchText(api.infoUrl, PAN_UA, headers),
            ).asJsonObject
            val success = runCatching { info.get("success")?.asBoolean }.getOrNull() ?: false
            if (!success) "" else {
                runCatching {
                    info.getAsJsonObject("data")?.get("nickname")?.asString.orEmpty()
                }.getOrDefault("")
            }
        }.getOrElse {
            AppLog.i("echo-desktop pan account " + target.id + " info failed: " + it.message)
            ""
        }
        if (nickname.isBlank()) return null
        AppLog.i("echo-desktop pan account " + target.id + " ok nickname=" + nickname + " member=" + memberOk)
        return Account(nickname, memberOk)
    }

    /**
     * 写入 jar 凭证：`cookie` + （夸克/UC）`nickname` / `member_type`。
     *
     * 三个字段缺一不可，见类注释；[account] 传 null 只会写出 `{"cookie":…}`，
     * 那只对百度有效（夸克/UC 需要先 [fetchAccount] 拿到账号信息）。
     */
    fun save(target: Target, cookie: String, account: Account? = null): Boolean {
        val value = cookie.trim()
        if (value.isEmpty()) return false
        return runCatching {
            val json = JsonObject().apply {
                addProperty("cookie", value)
                if (account != null) {
                    addProperty("nickname", account.nickname)
                    addProperty("member_type", account.memberType)
                }
            }
            val file = cookieFile(target)
            val tmp = File(file.absolutePath + ".tmp")
            tmp.writeText(json.toString())
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
            AppLog.i(
                "echo-desktop pan login saved " + target.fileName + " " + value.length + "B" +
                    (if (account != null) " nickname=" + account.nickname else " (cookie only)"),
            )
            true
        }.getOrElse {
            AppLog.e("echo-desktop pan login save failed: " + it.message)
            false
        }
    }

    /**
     * 把旧版本只写了 Cookie 的凭证补全（夸克/UC）。
     *
     * 老文件在 jar 眼里是「未登录」，所以启动时静默补一次；失败（Cookie 过期/断网）就保持原样，
     * 用户重新登录即可覆盖。返回修复成功的个数。
     */
    fun repairIncomplete(): Int {
        var fixed = 0
        for (target in targets) {
            if (!needsRepair(target)) continue
            val cookie = savedCookie(target)
            val account = fetchAccount(target, cookie) ?: continue
            if (save(target, cookie, account)) fixed++
        }
        if (fixed > 0) AppLog.i("echo-desktop pan credentials repaired=" + fixed)
        return fixed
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
