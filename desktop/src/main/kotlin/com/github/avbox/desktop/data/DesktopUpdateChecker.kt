package com.github.avbox.desktop.data

import com.github.avbox.osc.net.HttpClients
import com.github.avbox.osc.util.AppLog
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/** Release 附件（安装包）。 */
data class DesktopUpdateAsset(
    val name: String,
    val url: String,
    val size: Long,
)

/** GitHub Release 的最新桌面版本信息。 */
data class DesktopUpdateInfo(
    val tag: String,
    val version: String,
    val notes: String,
    val pageUrl: String,
    val assets: List<DesktopUpdateAsset> = emptyList(),
) {
    /** 优先 Windows 安装器：setup/install 命名的 exe → 其他 exe → msi。 */
    fun installerAsset(): DesktopUpdateAsset? {
        val candidates = assets.filter {
            val lower = it.name.lowercase()
            lower.endsWith(".exe") || lower.endsWith(".msi")
        }
        return candidates.firstOrNull {
            val lower = it.name.lowercase()
            lower.contains("setup") || lower.contains("install")
        } ?: candidates.firstOrNull { it.name.lowercase().endsWith(".exe") }
            ?: candidates.firstOrNull()
    }
}

/**
 * 桌面端检查更新：与手机端同一仓库（lwang1997/AVBox）的 GitHub Releases。
 *
 * 手机端 UpdateChecker 依赖 BuildConfig / Http，这里只保留桌面可用的部分：
 * 直连 + 加速镜像并发请求，取最快成功的结果；版本比较用语义化数字段。
 */
object DesktopUpdateChecker {

    private const val REPO = "lwang1997/AVBox"
    private const val API_PATH = "repos/$REPO/releases/latest"
    private const val RELEASES_PAGE = "https://github.com/$REPO/releases"

    /** 镜像清单与手机端 UpdateChecker 同步（2026-12-16 实测筛选，死镜像已移除）。 */
    private val apiUrls = listOf(
        "https://api.github.com/$API_PATH",
        "https://cdn.gh-proxy.com/https://api.github.com/$API_PATH",
        "https://gh.nxnow.top/https://api.github.com/$API_PATH",
        "https://gh-proxy.com/https://api.github.com/$API_PATH",
    )

    private val versionCodeRegex = Regex("<!--\\s*avbox-version-code\\s*:\\s*(\\d+)\\s*-->")

    @Volatile
    private var client: OkHttpClient? = null

    /** 安装包下载不能套用 API 的 12s 总超时。 */
    private val downloadClient: OkHttpClient by lazy {
        (HttpClients.defaultClient ?: OkHttpClient()).newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    fun releasesPage(): String = RELEASES_PAGE

    /** 并发拉取 Release，第一个成功解析的结果即采用。 */
    suspend fun fetchLatest(): DesktopUpdateInfo? = coroutineScope {
        apiUrls
            .map { url -> async(Dispatchers.IO) { runCatching { fetchOne(url) }.getOrNull() } }
            .awaitAll()
            .firstOrNull { it != null }
    }

    /** 当前版本是否低于 Release 版本（忽略开头的 v）。 */
    fun isNewer(info: DesktopUpdateInfo, current: String): Boolean =
        compareSemver(info.version, current) > 0

    private fun fetchOne(url: String): DesktopUpdateInfo? {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "AVBox-Desktop/1.0")
            .build()
        client().newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body.string()
            val obj = JsonParser.parseString(body).asJsonObject
            if (obj.get("draft")?.asBoolean == true) return null
            if (obj.get("prerelease")?.asBoolean == true) return null
            val tag = obj.get("tag_name")?.asString?.trim().orEmpty()
            if (tag.isEmpty()) return null
            val notes = obj.get("body")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
            val pageUrl = obj.get("html_url")?.asString?.takeIf { it.isNotBlank() } ?: RELEASES_PAGE
            val assets = obj.getAsJsonArray("assets")?.mapNotNull { element ->
                val asset = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                val name = asset.get("name")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                val url = asset.get("browser_download_url")
                    ?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                if (name.isBlank() || url.isBlank()) return@mapNotNull null
                DesktopUpdateAsset(name, url, asset.get("size")?.asLong ?: 0L)
            }.orEmpty()
            return DesktopUpdateInfo(
                tag = tag,
                version = tag.removePrefix("v").removePrefix("V"),
                notes = cleanNotes(notes),
                pageUrl = pageUrl,
                assets = assets,
            )
        }
    }

    private fun cleanNotes(body: String): String =
        versionCodeRegex.replace(body, "").replace("\r\n", "\n").trim()

    private fun compareSemver(left: String, right: String): Int {
        val a = semverParts(left)
        val b = semverParts(right)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }

    private fun semverParts(value: String): List<Int> =
        Regex("\\d+").findAll(value).map { it.value.toIntOrNull() ?: 0 }.toList()

    /**
     * 下载安装包：GitHub 直连失败时依次尝试加速镜像，支持进度回调。
     * 文件落到 `dir/<附件名>`，成功返回本地文件。
     */
    suspend fun downloadInstaller(
        asset: DesktopUpdateAsset,
        dir: File,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ): File? = kotlinx.coroutines.withContext(Dispatchers.IO) {
        dir.mkdirs()
        val safeName = asset.name.replace(Regex("""[\\/:*?"<>|]"""), "_").ifBlank { "AVBox-update.exe" }
        val target = File(dir, safeName)
        val mirrors = listOf(
            asset.url,
            "https://cdn.gh-proxy.com/" + asset.url,
            "https://gh.nxnow.top/" + asset.url,
            "https://gh-proxy.com/" + asset.url,
        )
        for (url in mirrors) {
            val ok = runCatching {
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", "AVBox-Desktop/1.0")
                    .build()
                downloadClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use false
                    val body = response.body ?: return@use false
                    val total = body.contentLength().takeIf { it > 0 } ?: asset.size
                    body.byteStream().use { input ->
                        target.outputStream().use { out ->
                            val buffer = ByteArray(64 * 1024)
                            var done = 0L
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                out.write(buffer, 0, read)
                                done += read
                                onProgress(done, total)
                            }
                        }
                    }
                    true
                }
            }.getOrDefault(false)
            if (ok && target.length() > 0) {
                AppLog.i("echo-desktop update downloaded ${target.absolutePath} bytes=${target.length()}")
                return@withContext target
            }
            runCatching { target.delete() }
        }
        null
    }

    /** 用系统默认方式启动安装器；失败返回 false。 */
    fun launchInstaller(file: File): Boolean = runCatching {
        if (java.awt.Desktop.isDesktopSupported() &&
            java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.OPEN)
        ) {
            java.awt.Desktop.getDesktop().open(file)
        } else {
            ProcessBuilder("cmd", "/c", "start", "", file.absolutePath).start()
        }
        true
    }.getOrElse {
        AppLog.e("echo-desktop update launch failed: " + it.message)
        false
    }

    private fun client(): OkHttpClient {
        client?.let { return it }
        val base = HttpClients.defaultClient ?: OkHttpClient()
        return base.newBuilder()
            .callTimeout(12, TimeUnit.SECONDS)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()
            .also {
                client = it
                AppLog.i("DesktopUpdate client ready")
            }
    }
}
