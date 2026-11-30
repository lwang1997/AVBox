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
            val master = pickBestVariant(url, content)
            if (master == null) {
                AppLog.i("echo-m3u81-to-play")
                processM3u8Content(url, content, headers, null)
            } else {
                fetchAndProcessForwardUrl(master, headers, url)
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

    /**
     * 主清单里被选中的那一档。保留 [streamInfLine] 与整份清单，用于重建「单档 + 音频组」的最小主清单。
     */
    private data class MasterInfo(
        val masterUrl: String,
        val masterContent: String,
        val streamInfLine: String,
        val variantUrl: String,
    )

    private val attrUriRegex = Regex("URI=\"([^\"]+)\"")

    /**
     * 从主清单里挑出画质最高的一档；返回 null 表示这不是主清单（不含 STREAM-INF）。
     *
     * 不能取第一条：Twitter 系 CDN 的 STREAM-INF 按码率升序排列，首条恒为最低档，
     * 取第一条会让整份主清单被塌缩成最低清。
     */
    private fun pickBestVariant(baseUrl: String, content: String): MasterInfo? {
        val lines = RegexUtils.getPattern("\\r?\\n").split(content, -1)
        var bestUrl = ""
        var bestStreamInf = ""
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
                        bestStreamInf = line
                    }
                    break
                }
            }
        }
        if (bestUrl.isEmpty()) return null
        AppLog.i("echo-m3u8-pick-best: area=$bestArea bandwidth=$bestBandwidth url=$bestUrl")
        return MasterInfo(baseUrl, content, bestStreamInf, bestUrl)
    }

    /**
     * 由原主清单重建只含 [videoUrl] 这一档的最小主清单，保留全部 EXT-X-MEDIA 组定义
     * （音频 / 字幕），并把属性里的 URI 转成绝对地址（播放器从本地代理加载，相对路径会解析错）。
     *
     * 为什么必须重建：音视频分离的源，变体清单是纯视频（init 段只有 vide 轨），
     * 直接播它会静音；而把整份主清单交回播放器又会触发自适应降档。
     */
    private fun buildSingleVariantMaster(master: MasterInfo, videoUrl: String): String {
        val lines = RegexUtils.getPattern("\\r?\\n").split(master.masterContent, -1)
        val sb = StringBuilder("#EXTM3U\n")
        var emitted = false
        var i = 0
        while (i < lines.size) {
            val line = lines[i].trim { it <= ' ' }
            i++
            if (line.isEmpty()) continue
            when {
                line.startsWith("#EXT-X-STREAM-INF") -> {
                    // 该档位紧随的 URI 行一并跳过，由 videoUrl 替代
                    while (i < lines.size && lines[i].trim().isEmpty()) i++
                    if (i < lines.size) i++
                    if (!emitted && line == master.streamInfLine) {
                        emitted = true
                        sb.append(line).append('\n')
                        // 兜底绝对化：这份清单由本地代理提供，相对路径会被解析到代理主机上
                        sb.append(resolveForwardUrl(master.masterUrl, videoUrl)).append('\n')
                    }
                }
                line.startsWith("#EXT-X-MEDIA:") ->
                    sb.append(absolutizeAttributeUri(master.masterUrl, line)).append('\n')
                line.startsWith("#EXTM3U") -> Unit
                else -> sb.append(line).append('\n')
            }
        }
        val hasAudio = sb.contains("TYPE=AUDIO")
        AppLog.i("echo-m3u8-single-master: audio=$hasAudio emitted=$emitted url=$videoUrl")
        return sb.toString()
    }

    private fun absolutizeAttributeUri(baseUrl: String, line: String): String {
        return attrUriRegex.replace(line) { m ->
            val uri = m.groupValues[1]
            if (uri.startsWith("http://") || uri.startsWith("https://")) {
                m.value
            } else {
                "URI=\"" + resolveForwardUrl(baseUrl, uri) + "\""
            }
        }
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
        master: MasterInfo? = null,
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
            if (master == null) {
                AppLog.i("echo-m3u8内容解析：未检测到广告，直接播媒体清单")
                deliver { callback.startPlayUrl(url, headers) }
            } else {
                // 无可删广告时同样要重建单档主清单：变体清单是纯视频，直接播会静音
                val playUrl = publishSingleVariantMaster(master, url)
                AppLog.i("echo-m3u8内容解析：未检测到广告，播单档主清单（含音频组）")
                deliver {
                    callback.onM3u8ProxyUrl(playUrl, master.masterUrl)
                    callback.startPlayUrl(playUrl, headers)
                }
            }
        } else {
            val videoProxyUrl = publishM3u8Content(purified)
            if (master == null) {
                deliver {
                    callback.onM3u8ProxyUrl(videoProxyUrl, url)
                    callback.startPlayUrl(videoProxyUrl, headers)
                }
            } else {
                // 视频走净化后的代理清单，音频组仍指向原站，两者靠重建的主清单合流
                val playUrl = publishSingleVariantMaster(master, videoProxyUrl)
                deliver {
                    callback.onM3u8ProxyUrl(playUrl, master.masterUrl)
                    callback.startPlayUrl(playUrl, headers)
                }
            }
            Toast.makeText(context, str(R.string.toast_ads_removed, totalAds), Toast.LENGTH_SHORT).show()
        }
    }

    private fun publishM3u8Content(content: String): String {
        val key = RemoteServer.putM3u8Content(content)
        return ControlManager.get().getAddress(true) + "proxyM3u8?k=" + key
    }

    private fun publishSingleVariantMaster(master: MasterInfo, videoUrl: String): String {
        return publishM3u8Content(buildSingleVariantMaster(master, videoUrl))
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
        master: MasterInfo,
        headers: HashMap<String, String>?,
        fallbackUrl: String,
    ) {
        val content = try {
            request(master.variantUrl, headers)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.e("echo-重定向 m3u8 请求错误: " + e)
            deliver { callback.startPlayUrl(fallbackUrl, headers) }
            return
        }
        AppLog.i("echo-m3u82-to-play")
        processM3u8Content(master.variantUrl, content, headers, master)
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
