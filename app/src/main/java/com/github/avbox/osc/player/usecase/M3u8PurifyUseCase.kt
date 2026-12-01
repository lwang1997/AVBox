package com.github.avbox.osc.player.usecase

import android.content.Context
import android.widget.Toast
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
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
import java.util.concurrent.ConcurrentHashMap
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
        // 新一轮起播，旧的降档映射不再有效
        variantPlans.clear()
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
            // MediaCodec 能力查询首次可能较慢，放到 IO 线程，避免卡主线程
            val master = withContext(Dispatchers.IO) { pickBestVariant(url, content) }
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

    /** 主清单里的一个变体档位。 */
    private data class VariantCandidate(
        val url: String,
        val streamInfLine: String,
        val area: Long,
        val bandwidth: Long,
        val decodable: Boolean,
    )

    /**
     * 主清单里被选中的那一档。保留整份清单与候选列表（按画质从高到低），
     * 用于重建「单档 + 音频组」的最小主清单，以及解码失败时降档重试。
     */
    private data class MasterInfo(
        val masterUrl: String,
        val masterContent: String,
        val streamInfLine: String,
        val variantUrl: String,
        /** 已按画质从高到低排序；[streamInfLine] / [variantUrl] 是其中的第 0 档。 */
        val variants: List<VariantCandidate>,
    )

    /**
     * 从主清单里挑出画质最高、且本机可解码的一档；返回 null 表示这不是主清单（不含 STREAM-INF）。
     *
     * 不能取第一条：Twitter 系 CDN 的 STREAM-INF 按码率升序排列，首条恒为最低档，
     * 取第一条会让整份主清单被塌缩成最低清。
     */
    private fun pickBestVariant(baseUrl: String, content: String): MasterInfo? {
        val lines = RegexUtils.getPattern("\\r?\\n").split(content, -1)
        val candidates = ArrayList<VariantCandidate>()
        for (i in lines.indices) {
            val line = lines[i].trim { it <= ' ' }
            if (!line.startsWith("#EXT-X-STREAM-INF")) continue
            val area = streamResolutionArea(line)
            val bandwidth = streamBandwidth(line)
            for (j in i + 1 until lines.size) {
                val targetLine = lines[j].trim { it <= ' ' }
                if (targetLine.isEmpty()) continue
                if (isValidM3u8Line(targetLine)) {
                    candidates.add(
                        VariantCandidate(
                            url = resolveForwardUrl(baseUrl, targetLine),
                            streamInfLine = line,
                            area = area,
                            bandwidth = bandwidth,
                            decodable = isVariantDecodable(line),
                        ),
                    )
                    break
                }
            }
        }
        if (candidates.isEmpty()) return null
        val ranked = candidates.sortedWith(
            compareByDescending<VariantCandidate> { it.area }.thenByDescending { it.bandwidth },
        )
        // 优先选本机可解码的最高档；全都解不了时退回最高档，交给播放器/软解兜底
        val selected = ranked.firstOrNull { it.decodable } ?: ranked.first()
        if (ranked.none { it.decodable }) {
            AppLog.i("echo-m3u8-pick-best: 所有档位均不在 MediaCodec 能力表内，仍选最高档")
        }
        AppLog.i(
            "echo-m3u8-pick-best: area=${selected.area} bandwidth=${selected.bandwidth}" +
                " decodable=${selected.decodable} candidates=${ranked.size} url=${selected.url}",
        )
        return MasterInfo(baseUrl, content, selected.streamInfLine, selected.url, ranked)
    }

    /** 档位的 CODECS 是否可被本机解码；无法判定（无 CODECS / 未知编码）时按可解处理。 */
    private fun isVariantDecodable(streamInf: String): Boolean {
        val codecs = streamCodecs(streamInf) ?: return true
        return codecs.split(",").all { codec ->
            val name = codec.trim()
            if (name.isEmpty()) return@all true
            isCodecDecodable(name)
        }
    }

    private fun isCodecDecodable(codec: String): Boolean {
        val mimes = when {
            codec.startsWith("avc1") || codec.startsWith("avc3") -> listOf(MimeTypes.VIDEO_H264)
            codec.startsWith("hvc1") || codec.startsWith("hev1") -> listOf(MimeTypes.VIDEO_H265)
            // 杜比视界在 ExoPlayer 里可回退到 HEVC 解码，任一可用即可
            codec.startsWith("dvh1") || codec.startsWith("dvhe") ->
                listOf(MimeTypes.VIDEO_DOLBY_VISION, MimeTypes.VIDEO_H265)
            codec.startsWith("av01") -> listOf(MimeTypes.VIDEO_AV1)
            codec.startsWith("vp09") -> listOf(MimeTypes.VIDEO_VP9)
            codec.startsWith("mp4a") -> listOf(MimeTypes.AUDIO_AAC)
            codec.startsWith("ac-3") -> listOf(MimeTypes.AUDIO_AC3)
            codec.startsWith("ec-3") -> listOf(MimeTypes.AUDIO_E_AC3)
            codec.startsWith("opus") -> listOf(MimeTypes.AUDIO_OPUS)
            codec.startsWith("flac") -> listOf(MimeTypes.AUDIO_FLAC)
            else -> return true
        }
        return try {
            mimes.any { MediaCodecUtil.getDecoderInfos(it, false, false).isNotEmpty() }
        } catch (e: Exception) {
            true
        }
    }

    private fun streamCodecs(streamInf: String): String? {
        val m = RegexUtils.getPattern("CODECS=\"([^\"]+)\"").matcher(streamInf)
        if (!m.find()) return null
        return m.group(1)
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
        // 音视频完全分离的源只净化视频清单，音频清单仍带广告段，两边时间线会错位。
        // 宁可跳过本片的广告剔除，也不能造成音画不同步。
        if (master != null && hasSeparateAudio(master)) {
            AppLog.i("echo-m3u8-sync-guard: 音视频分离，跳过广告剔除以保持同步")
            deliverSingleVariantMaster(master, url, headers)
            return
        }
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
                AppLog.i("echo-m3u8内容解析：未检测到广告，播单档主清单（含音频组）")
                deliverSingleVariantMaster(master, url, headers)
            }
        } else {
            val videoProxyUrl = publishM3u8Content(purified)
            if (master == null) {
                deliver {
                    callback.onM3u8ProxyUrl(videoProxyUrl, url)
                    callback.startPlayUrl(videoProxyUrl, headers)
                }
            } else {
                // 音视频同轨（选中档位无外挂音频组）：视频走净化后的代理清单即可
                deliverSingleVariantMaster(master, videoProxyUrl, headers)
            }
            Toast.makeText(context, str(R.string.toast_ads_removed, totalAds), Toast.LENGTH_SHORT).show()
        }
    }

    /** 选中的档位是否挂了外部音频组（音视频完全分离的源）。 */
    private fun hasSeparateAudio(master: MasterInfo): Boolean =
        master.streamInfLine.contains("AUDIO=\"")

    private suspend fun deliverSingleVariantMaster(
        master: MasterInfo,
        videoUrl: String,
        headers: HashMap<String, String>?,
    ) {
        val playUrl = publishSingleVariantMaster(master, master.streamInfLine, videoUrl)
        // 记住候选档位，解码失败时按这个映射降档重试一次
        variantPlans[playUrl] = VariantPlan(master, master.variants)
        deliver {
            callback.onM3u8ProxyUrl(playUrl, master.masterUrl)
            callback.startPlayUrl(playUrl, headers)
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

    companion object {

        private val purifyLock = Mutex()

        @Volatile
        private var activeJob: Job? = null

        private val attrUriRegex = Regex("URI=\"([^\"]+)\"")

        /** 当前播放的单档主清单地址 -> 候选档位，供解码失败时降档（一次性）。 */
        private val variantPlans = ConcurrentHashMap<String, VariantPlan>()

        private class VariantPlan(
            val master: MasterInfo,
            val variants: List<VariantCandidate>,
            @Volatile var index: Int = 0,
        )

        fun cancelActive() {
            activeJob?.cancel()
        }

        /**
         * 播放解码失败时取下一个可解码的低档，发布新的单档主清单并返回其代理地址。
         * 只在「锁最高档」策略下使用；没有后续档位时返回 null。
         */
        @JvmStatic
        fun downgrade(proxyUrl: String): String? {
            val plan = variantPlans[proxyUrl] ?: return null
            val start = plan.index + 1
            if (start >= plan.variants.size) return null
            // 优先取下一个可解码的档位；都不在能力表内时仍取紧跟的下一档兜底
            var chosen = -1
            for (i in start until plan.variants.size) {
                if (plan.variants[i].decodable) {
                    chosen = i
                    break
                }
            }
            if (chosen < 0) chosen = start
            val candidate = plan.variants[chosen]
            plan.index = chosen
            val playUrl = publishSingleVariantMaster(plan.master, candidate.streamInfLine, candidate.url)
            variantPlans.remove(proxyUrl)
            variantPlans[playUrl] = plan
            AppLog.i(
                "echo-m3u8-downgrade: area=${candidate.area} bandwidth=${candidate.bandwidth}" +
                    " decodable=${candidate.decodable} url=$playUrl",
            )
            return playUrl
        }

        private fun publishM3u8Content(content: String): String {
            val key = RemoteServer.putM3u8Content(content)
            return ControlManager.get().getAddress(true) + "proxyM3u8?k=" + key
        }

        private fun publishSingleVariantMaster(
            master: MasterInfo,
            streamInfLine: String,
            videoUrl: String,
        ): String {
            return publishM3u8Content(buildSingleVariantMaster(master, streamInfLine, videoUrl))
        }

        /**
         * 由原主清单重建只含 [streamInfLine] 这一档的最小主清单，保留全部 EXT-X-MEDIA 组定义
         * （音频 / 字幕），并把属性里的 URI 转成绝对地址（播放器从本地代理加载，相对路径会解析错）。
         *
         * 为什么必须重建：音视频分离的源，变体清单是纯视频（init 段只有 vide 轨），
         * 直接播它会静音；而把整份主清单交回播放器又会触发自适应降档。
         */
        private fun buildSingleVariantMaster(
            master: MasterInfo,
            streamInfLine: String,
            videoUrl: String,
        ): String {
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
                        if (!emitted && line == streamInfLine) {
                            emitted = true
                            sb.append(line).append('\n')
                            // 兜底绝对化：这份清单由本地代理提供，相对路径会被解析到代理主机上
                            sb.append(resolveForwardUrl(master.masterUrl, videoUrl)).append('\n')
                        }
                    }
                    // 这两类标签引用的都是被剔除掉的其它档位 / 外部引导服务，保留会引入错误 URI
                    line.startsWith("#EXT-X-I-FRAME-STREAM-INF") -> Unit
                    line.startsWith("#EXT-X-CONTENT-STEERING") -> Unit
                    line.startsWith("#EXTM3U") -> Unit
                    // 所有带 URI 属性的标签（EXT-X-MEDIA / SESSION-KEY / SESSION-DATA 等）都要绝对化
                    line.contains("URI=\"") ->
                        sb.append(absolutizeAttributeUri(master.masterUrl, line)).append('\n')
                    else -> sb.append(line).append('\n')
                }
            }
            if (!emitted) {
                // 理论上不会发生（选中的 STREAM-INF 行必然来自原清单），兜底补上选中档位，
                // 避免产出没有变体的空主清单导致播放直接失败。
                AppLog.i("echo-m3u8-single-master: stream-inf 未匹配，追加兜底档位")
                sb.append(streamInfLine).append('\n')
                sb.append(resolveForwardUrl(master.masterUrl, videoUrl)).append('\n')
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
    }
}
