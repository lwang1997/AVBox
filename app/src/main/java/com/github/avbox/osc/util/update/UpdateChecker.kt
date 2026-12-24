package com.github.avbox.osc.util.update

import com.github.avbox.osc.BuildConfig
import com.github.avbox.osc.net.HttpClients
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.net.Http
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * 读取 GitHub Releases 并做镜像测速。
 * 只依赖 net/util，不引用 UI，供 [UpdateManager] 调用。
 */
object UpdateChecker {

    const val REPO = "lwang1997/AVBox"

    private const val API_PATH = "repos/$REPO/releases/latest"

    /**
     * 镜像前缀由 [UpdateMirrors] 统一给出：内置兜底 + 远端下发（镜像失效不用发版）。
     * 前缀只做拼接，不改变目标仓库。
     */
    private suspend fun apiUrls(): List<String> =
        UpdateMirrors.prefixes().map { UpdateMirrors.join(it, "https://api.github.com/$API_PATH") }

    /** 单个候选的吞吐采样上限：4 个源并发探测，最多约 2MB 流量。 */
    private const val PROBE_MAX_BYTES = 512 * 1024

    /** 采样窗口下限：太短会被首包瞬时速度带偏——首包快不等于 67MB 的大文件也快。 */
    private const val PROBE_WINDOW_MS = 2000L

    /** 弱网下读不满样本会一直挂着，15s 没读够就判该源失败、排到兜底位。 */
    private const val PROBE_TIMEOUT_SECONDS = 15L

    private val versionCodeRegex = Regex("<!--\\s*avbox-version-code\\s*:\\s*(\\d+)\\s*-->")

    @Volatile
    private var probeClient: OkHttpClient? = null

    fun releasesPage(): String = "https://github.com/$REPO/releases"

    /** 并发拉取 Release，第一个成功解析的结果即采用。 */
    suspend fun fetchLatestRelease(): UpdateInfo? = coroutineScope {
        val urls = apiUrls()
        val results = Channel<UpdateInfo?>(urls.size)
        val jobs = urls.map { url ->
            launch(Dispatchers.IO) {
                val value = runCatching { fetchOne(url) }
                    .onFailure {
                        if (it !is CancellationException) {
                            AppLog.e("UpdateChecker", "fetch failed: $url", it)
                        }
                    }
                    .getOrNull()
                results.trySend(value)
            }
        }
        var remaining = urls.size
        while (remaining > 0) {
            val value = results.receive()
            remaining--
            if (value != null) {
                jobs.forEach { it.cancel() }
                results.close()
                return@coroutineScope value
            }
        }
        null
    }

    /** 当前安装包是否低于 Release 版本。优先用 versionCode，旧 Release 回退语义化版本。 */
    fun isNewer(info: UpdateInfo): Boolean {
        info.versionCode?.let { return it > BuildConfig.VERSION_CODE }
        return compareSemver(info.versionName, BuildConfig.VERSION_NAME) > 0
    }

    /**
     * 对直链和所有镜像做**吞吐**采样（最多读 512KB / 2 秒），按吞吐降序返回；
     * 采样失败的地址排在最后作为兜底，保证至少还有重试机会。
     *
     * 为什么不用首包耗时：实测 gh.nxnow.top 首包 2.6s（看着最快）但持续吞吐只有 72KB/s，
     * 67MB 的包要下 15 分钟；按首包排序会把它排到直连前面，用户看到的就是「有进度但不动」。
     */
    suspend fun rankedApkUrls(directUrl: String): List<String> = coroutineScope {
        val candidates = UpdateMirrors.prefixes()
            .map { UpdateMirrors.join(it, directUrl) }
            .distinct()
        val probed = candidates.map { url ->
            async(Dispatchers.IO) { url to probe(url) }
        }.awaitAll()
        val reachable = probed.filter { it.second != null }.sortedByDescending { it.second }
        reachable.map { it.first } + probed.filter { it.second == null }.map { it.first }
    }

    private suspend fun fetchOne(url: String): UpdateInfo? {
        val body = Http.get(url) {
            headers("Accept", "application/vnd.github+json")
            headers("User-Agent", "AVBox-Update/1.0")
        }
        return parseRelease(body)
    }

    private fun parseRelease(json: String): UpdateInfo? {
        val obj = JsonParser.parseString(json).asJsonObject
        if (obj.get("draft")?.asBoolean == true) return null
        if (obj.get("prerelease")?.asBoolean == true) return null

        val tag = obj.get("tag_name")?.asString?.trim().orEmpty()
        if (tag.isEmpty()) return null

        val body = obj.get("body")?.takeIf { it.isJsonPrimitive }?.asString ?: ""
        val pageUrl = obj.get("html_url")?.asString ?: releasesPage()
        val assets = obj.get("assets")?.takeIf { it.isJsonArray }?.asJsonArray ?: return null

        var apkAsset: JsonObject? = null
        for (element in assets) {
            if (!element.isJsonObject) continue
            val asset = element.asJsonObject
            val name = asset.get("name")?.asString ?: continue
            if (!name.endsWith(".apk", ignoreCase = true)) continue
            // 优先 arm64 包；没有就退回任意 apk。
            if (apkAsset == null || name.contains("arm64", ignoreCase = true)) apkAsset = asset
        }
        val asset = apkAsset ?: return null
        val downloadUrl = asset.get("browser_download_url")?.asString ?: return null
        val apkName = asset.get("name")?.asString ?: return null
        val sizeBytes = asset.get("size")?.asLong ?: 0L
        val versionCode = versionCodeRegex.find(body)?.groupValues?.getOrNull(1)?.toLongOrNull()

        return UpdateInfo(
            versionName = tag.removePrefix("v").removePrefix("V"),
            versionCode = versionCode,
            notes = cleanNotes(body),
            apkUrl = downloadUrl,
            apkName = apkName,
            sizeBytes = sizeBytes,
            pageUrl = pageUrl,
        )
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

    /** 采样单个地址的吞吐（字节/秒）：读满 512KB 或跑满 2 秒即停；失败返回 null。 */
    private fun probe(url: String): Long? {
        return try {
            val request = Request.Builder()
                .url(url)
                .header("Range", "bytes=0-${PROBE_MAX_BYTES - 1}")
                .header("Accept-Encoding", "identity")
                .build()
            val start = System.nanoTime()
            val bytes = client().newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val input = response.body.byteStream()
                val buffer = ByteArray(16 * 1024)
                var read = 0
                var elapsedMs = 0L
                while (read < PROBE_MAX_BYTES && elapsedMs < PROBE_WINDOW_MS) {
                    val count = input.read(buffer)
                    if (count <= 0) break
                    read += count
                    elapsedMs = (System.nanoTime() - start) / 1_000_000L
                }
                read
            }
            if (bytes <= 0) return null
            val totalMs = ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
            bytes * 1000L / totalMs
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            null
        }
    }

    private fun client(): OkHttpClient {
        probeClient?.let { return it }
        val base = HttpClients.defaultClient ?: OkHttpClient()
        return base.newBuilder()
            .callTimeout(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .connectTimeout(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
            .also { probeClient = it }
    }
}
