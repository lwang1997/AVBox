package com.github.avbox.osc.player.usecase

import android.content.Context
import android.widget.Toast
import com.github.avbox.osc.R
import com.github.avbox.osc.base.App
import com.github.avbox.osc.server.ControlManager
import com.github.avbox.osc.server.RemoteServer
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.LanguageManager
import com.github.avbox.osc.player.usecase.M3u8
import com.github.avbox.osc.util.RegexUtils
import com.github.avbox.osc.util.net.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.MalformedURLException
import java.net.URL
import java.util.HashMap
import kotlin.coroutines.coroutineContext

class M3u8PurifyUseCase(context: Context, private val callback: Callback) {

    interface Callback {
        fun startPlayUrl(url: String?, headers: HashMap<String, String>?)

        fun onM3u8ProxyUrl(proxyUrl: String?, sourceUrl: String?)
    }

    private fun str(resId: Int, vararg args: Any?): String {
        val app = App.getInstance() ?: return ""
        return LanguageManager.localized(app).getString(resId, *args)
    }

    private val context: Context = context.applicationContext

    private val scope: CoroutineScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }

    fun playM3u8(url: String, headers: HashMap<String, String>?) {
        if (url.contains("url=")) {
            callback.startPlayUrl(url, headers)
            return
        }
        cancelActive()
        val round = scope.launch {
            val content = try {
                request(url, headers)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.e("echo-m3u8请求错误1: " + e)
                deliver { callback.startPlayUrl(url, headers) }
                return@launch
            }
            if (!content.startsWith("#EXTM3U")) {
                deliver { callback.startPlayUrl(url, headers) }
                return@launch
            }
            val forwardUrl = extractForwardUrl(url, content)
            if (forwardUrl.isEmpty()) {
                AppLog.i("echo-m3u81-to-play")
                processM3u8Content(url, content, headers)
            } else {
                fetchAndProcessForwardUrl(forwardUrl, headers, url)
            }
        }
        activeJob = round
    }

    private suspend fun deliver(block: () -> Unit) {
        if (activeJob === coroutineContext[Job]) activeJob = null
        block()
    }

    private suspend fun request(url: String, headers: HashMap<String, String>?): String {
        return Http.get(url) {
            if (headers != null) {
                for ((key, value) in headers) {
                    this.headers(key, value)
                }
            }
        }
    }

    private fun extractForwardUrl(baseUrl: String, content: String): String {
        // 多码率 master 必须挑「画质最高」的一路再下钻，不能取第一条：
        // Twitter 系 CDN 的 STREAM-INF 按码率升序排列，首条恒为最低档，
        // 取第一条会让整份 master 被塌缩成最低清（表现为「只能播最低分辨率」）。
        val lines = RegexUtils.getPattern("\\r?\\n").split(content, -1)
        var bestUrl = ""
        var bestArea = -1L
        var bestBandwidth = -1L
        for (i in lines.indices) {
            val line = lines[i].trim { it <= ' ' }
            if (!line.startsWith("#EXT-X-STREAM-INF")) continue
            val area = streamResolutionArea(line)
            val bandwidth = streamBandwidth(line)
            for (j in i + 1 until lines.size) {
                val targetLine = lines[j].trim { it <= ' ' }
                if (targetLine.isEmpty()) continue
                if (isValidM3u8Line(targetLine)) {
                    val better = if (area != bestArea) {
                        area > bestArea
                    } else {
                        bandwidth > bestBandwidth
                    }
                    if (better) {
                        bestArea = area
                        bestBandwidth = bandwidth
                        bestUrl = resolveForwardUrl(baseUrl, targetLine)
                    }
                    break
                }
            }
        }
        if (bestUrl.isNotEmpty()) {
            AppLog.i("echo-m3u8-pick-best: area=$bestArea bandwidth=$bestBandwidth url=$bestUrl")
        }
        return bestUrl
    }

    private fun streamResolutionArea(streamInf: String): Long {
        val m = RegexUtils.getPattern("RESOLUTION=(\\d+)x(\\d+)").matcher(streamInf)
        if (!m.find()) return 0L
        val w = m.group(1)?.toLongOrNull() ?: return 0L
        val h = m.group(2)?.toLongOrNull() ?: return 0L
        return w * h
    }

    private fun streamBandwidth(streamInf: String): Long {
        val avg = RegexUtils.getPattern("AVERAGE-BANDWIDTH=(\\d+)").matcher(streamInf)
        if (avg.find()) return avg.group(1)?.toLongOrNull() ?: 0L
        val b = RegexUtils.getPattern("BANDWIDTH=(\\d+)").matcher(streamInf)
        if (b.find()) return b.group(1)?.toLongOrNull() ?: 0L
        return 0L
    }

    private fun isValidM3u8Line(line: String): Boolean {
        return !line.startsWith("#") && (line.endsWith(".m3u8") || line.contains(".m3u8?"))
    }

    private suspend fun processM3u8Content(
        url: String,
        content: String,
        headers: HashMap<String, String>?,
        originMaster: String? = null,
    ) {
        val basePath = getBasePath(url)
        // 净化开关已含去广告增强（规则 + 指纹探测），只在开关闭合时进入本管线
        val segBefore = countSegments(content)
        val working = withContext(Dispatchers.IO) {
            AdContentProbe.dropAdSegments(content, url, headers)
        }
        val probeDropped = segBefore - countSegments(working)
        if (probeDropped > 0) AppLog.i("echo-m3u8内容解析：指纹探测剔除 " + probeDropped + " 段")
        val (purified, adCount) = purifyLock.withLock {
            withContext(Dispatchers.IO) {
                val result = M3u8.purify(basePath, working, true)
                result to M3u8.currentAdCount
            }
        }
        val totalAds = adCount + probeDropped
        if (purified == null || totalAds == 0) {
            // 没有可删的广告时把原始 master 还回去，让播放器按 RESOLUTION/BANDWIDTH 自适应，
            // 否则整份多码率清单会被塌缩成下钻到的那一路（弱网下即恒定最低清）。
            val playUrl = originMaster ?: url
            val suffix = if (originMaster != null) "，回退原始 master 保留自适应" else ""
            AppLog.i("echo-m3u8内容解析：未检测到广告$suffix")
            deliver { callback.startPlayUrl(playUrl, headers) }
        } else {
            val key = RemoteServer.putM3u8Content(purified)
            val proxyUrl = ControlManager.get().getAddress(true) + "proxyM3u8?k=" + key
            deliver {
                callback.onM3u8ProxyUrl(proxyUrl, url)
                callback.startPlayUrl(proxyUrl, headers)
            }
            Toast.makeText(context, str(R.string.toast_ads_removed, totalAds), Toast.LENGTH_SHORT).show()
        }
    }

    private fun countSegments(content: String): Int {
        var n = 0
        for (line in RegexUtils.getPattern("\\r?\\n").split(content)) {
            val t = line.trim { it <= ' ' }
            if (t.isNotEmpty() && !t.startsWith("#")) n++
        }
        return n
    }

    private suspend fun fetchAndProcessForwardUrl(
        forwardUrl: String,
        headers: HashMap<String, String>?,
        fallbackUrl: String,
    ) {
        val content = try {
            request(forwardUrl, headers)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.e("echo-重定向 m3u8 请求错误: " + e)
            deliver { callback.startPlayUrl(fallbackUrl, headers) }
            return
        }
        AppLog.i("echo-m3u82-to-play")
        processM3u8Content(forwardUrl, content, headers, fallbackUrl)
    }

    private fun getBasePath(url: String): String {
        // 取播放地址所在目录（含末尾 /）。旧实现 parts[0]+"/" 对 https://host/dir/x.m3u8
        // 只会得到 "https:/"，相对路径分片会被解析成 https:/seg.ts → OkHttp 视 host 为 seg.ts → DNS 失败
        val clean = url.substringBefore('?').substringBefore('#')
        val idx = clean.lastIndexOf('/')
        if (idx < 0) return "$clean/"
        val dir = clean.substring(0, idx + 1)
        return if (dir.endsWith("://")) "$clean/" else dir
    }

    private fun resolveForwardUrl(baseUrl: String, line: String): String {
        return try {
            val base = URL(baseUrl)
            val resolved = URL(base, line)
            resolved.toString()
        } catch (e: MalformedURLException) {
            AppLog.e("echo-resolveForwardUrl异常: " + e.message)
            line
        }
    }

    companion object {

        private val purifyLock = Mutex()

        @Volatile
        private var activeJob: Job? = null

        fun cancelActive() {
            activeJob?.cancel()
        }
    }
}
