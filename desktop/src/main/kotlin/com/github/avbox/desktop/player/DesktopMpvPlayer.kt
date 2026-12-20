package com.github.avbox.desktop.player

import com.github.avbox.osc.player.effect.PictureProfile
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys
import kotlin.math.abs
import com.sun.jna.Pointer
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.min

/** 一轨音轨/字幕（`track-list` 的投影）。 */
data class MpvTrack(
    val id: Int,
    val type: String,
    val title: String,
    val lang: String,
    val selected: Boolean,
) {
    /** 展示名：`标题 · 语言`，都为空时退回「音轨 N」。 */
    fun display(typeLabel: String): String {
        val parts = listOf(title, lang).filter { it.isNotBlank() }
        return if (parts.isEmpty()) "$typeLabel $id" else parts.joinToString(" · ")
    }
}

/** 一次 snapshot 的播放状态值（200ms 轮询）。 */
data class MpvSnapshot(
    val positionMs: Long,
    val durationMs: Long,
    val paused: Boolean,
    val pausedForCache: Boolean,
    val eofReached: Boolean,
    val width: Int,
    val height: Int,
    val speed: Float,
    val volume: Int,
    val voConfigured: Boolean,
    val cachedMs: Long,
    val muted: Boolean = false,
    val subtitleVisible: Boolean = true,
    /** 播放信息面板用的媒体元数据。 */
    val videoCodec: String = "",
    val pixelFormat: String = "",
    val fps: Double = 0.0,
    val videoBitrate: Long = 0L,
    val primaries: String = "",
    val hwdecCurrent: String = "",
)

/** 播放事件回调。 */
interface MpvKernelListener {
    fun onFileLoaded() {}
    fun onPlaybackRestart() {}
    fun onEndFile(reason: Int, error: Int) {}
    fun onShutdown() {}
    fun onTick(snapshot: MpvSnapshot) {}
}

/**
 * libmpv 播放内核（对齐上游 DesktopMpvKernel）：`vo=libmpv` + software render。
 * 事件泵线程翻译 mpv 事件并按 200ms 产出 [MpvSnapshot]。
 */
class DesktopMpvPlayer private constructor(
    private val api: MpvLibrary,
    private val handle: Pointer,
    private val listener: MpvKernelListener,
    private var hwdecEnabled: Boolean,
) {

    @Volatile
    private var running: Boolean = true

    @Volatile
    var closed: Boolean = false
        private set

    @Volatile
    private var decoderName: String? = null

    /** GPU 渲染是否真的启用（用户着色器只有 GPU 后端生效）。 */
    @Volatile
    var gpuRenderActive: Boolean = false
        private set

    /** mpv 是否已接受用户着色器链（`glsl-shaders` 设置成功且非空）。 */
    @Volatile
    var glslShadersActive: Boolean = false
        private set

    /** 当前画面预设映射出的 lavfi 滤镜链；换集 loadfile 后要重设，不能丢。 */
    @Volatile
    private var pictureFilter: String = ""

    @Volatile
    var glslShaderCount: Int = 0
        private set

    /** mpv 日志里出现过 shader/glsl 编译或加载错误。 */
    @Volatile
    var glslShaderError: Boolean = false
        private set

    @Volatile
    private var videoWidth: Int = 0

    @Volatile
    private var videoHeight: Int = 0

    private var pump: Thread? = null

    val renderHandle: Pointer get() = handle

    fun isHardwareDecode(): Boolean = hwdecEnabled

    // ---------------- 播放控制 ----------------

    /** 加载媒体。headers 里的键值对转 http-header-fields；hls=true 时强制 hls demuxer。 */
    fun load(
        url: String,
        headers: Map<String, String> = emptyMap(),
        startMs: Long = 0L,
        hls: Boolean = false,
        httpProxy: String? = null,
    ) {
        if (closed) return
        val fields = headers.entries
            .filter { it.key.isNotBlank() && it.value.isNotBlank() }
            .joinToString(",") { it.key.trim() + ": " + it.value.trim().replace(",", " ") }
        api.mpv_set_property_string(handle, "http-header-fields", fields)
        // 每次 load 都覆盖：切到无代理配置时要能清掉上一次设置
        api.mpv_set_property_string(handle, "http-proxy", httpProxy.orEmpty())
        api.mpv_set_property_string(handle, "hwdec", hwdecValue())
        api.mpv_set_property_string(handle, "pause", "no")
        api.mpv_set_property_string(handle, "demuxer-lavf-format", if (hls) "hls" else "")
        // 缓冲倍数（设置页 1..10x）→ demuxer 前向/回退缓存上限
        val times = bufferTimes()
        api.mpv_set_property_string(handle, "demuxer-max-bytes", (DEMUXER_MAX_BYTES_PER_UNIT * times).toString())
        api.mpv_set_property_string(
            handle,
            "demuxer-max-back-bytes",
            (DEMUXER_MAX_BACK_BYTES_PER_UNIT * times).toString(),
        )
        val start = if (startMs > 0L) String.format(Locale.US, "%.3f", startMs / 1000.0) else "0"
        api.mpv_set_property_string(handle, "start", start)
        val code = api.mpv_command(handle, MpvLibrary.args("loadfile", url))
        // vf 是 per-file 选项，loadfile 开始加载新文件时会被重置，必须在 loadfile 之后再写一次；
        // 空串表示清掉滤镜链（默认预设 / 已重置），不会再额外引入软件滤镜
        api.mpv_set_property_string(handle, "vf", pictureFilter)
        AppLog.i("echo-mpv-loadfile: code=$code start=${startMs}ms hls=$hls url=$url")
    }

    fun play() {
        if (!closed) api.mpv_set_property_string(handle, "pause", "no")
    }

    fun pause() {
        if (!closed) api.mpv_set_property_string(handle, "pause", "yes")
    }

    fun setPaused(paused: Boolean) = if (paused) pause() else play()

    fun seekTo(positionMs: Long) {
        if (closed) return
        val target = (max(positionMs, 0L) / 1000.0).toString()
        api.mpv_command(handle, MpvLibrary.args("seek", target, "absolute", "exact"))
    }

    fun setSpeed(speed: Float) {
        if (closed) return
        api.mpv_set_property_string(handle, "speed", String.format(Locale.US, "%.2f", speed))
    }

    fun setVolume(volume: Int) {
        if (closed) return
        api.mpv_set_property_string(handle, "volume", volume.coerceIn(0, 150).toString())
    }

    fun setHwdec(enabled: Boolean) {
        if (closed) return
        hwdecEnabled = enabled
        api.mpv_set_property_string(handle, "hwdec", hwdecValue())
    }

    fun isMuted(): Boolean = MpvLibrary.flag(api, handle, "mute")

    fun setMuted(muted: Boolean) {
        if (closed) return
        api.mpv_set_property_string(handle, "mute", if (muted) "yes" else "no")
    }

    /** 字幕开关（`sid` 在无字幕时为空，用 sub-visibility 控制显隐更稳）。 */
    fun setSubtitleVisible(visible: Boolean) {
        if (closed) return
        api.mpv_set_property_string(handle, "sub-visibility", if (visible) "yes" else "no")
    }

    fun isSubtitleVisible(): Boolean = MpvLibrary.flag(api, handle, "sub-visibility")

    /** 选择音轨 / 字幕轨；id = -1 表示关闭。 */
    fun setAudioTrack(id: Int) {
        if (closed) return
        api.mpv_set_property_string(handle, "aid", if (id <= 0) "no" else id.toString())
    }

    fun setSubtitleTrack(id: Int) {
        if (closed) return
        api.mpv_set_property_string(handle, "sid", if (id <= 0) "no" else id.toString())
    }

    /** 选择视频轨；id = -1 表示关闭画面轨（mpv `vid=no`）。 */
    fun setVideoTrack(id: Int) {
        if (closed) return
        api.mpv_set_property_string(handle, "vid", if (id <= 0) "no" else id.toString())
    }

    /** 加载外部字幕文件（在线搜索下载后调用），默认选中新加的字幕轨。 */
    fun addSubtitle(path: String) {
        if (closed) return
        val code = api.mpv_command(handle, MpvLibrary.args("sub-add", path, "select"))
        AppLog.i("echo-mpv sub-add code=$code path=$path")
    }

    /**
     * 画面比例覆盖。value 取 `"-1"`（按视频原始比例）/ `"16:9"` / `"4:3"` 等。
     * mpv 0.36+ 用 `video-aspect-override`，旧版是 `video-aspect`，两个都写一次保证兼容。
     */
    fun setAspectOverride(value: String) {
        if (closed) return
        api.mpv_set_property_string(handle, "video-aspect-override", value)
        api.mpv_set_property_string(handle, "video-aspect", value)
    }

    /** 画面填充（1.0 = 裁掉黑边铺满，0.0 = 完整显示）。 */
    fun setPanscan(value: Float) {
        if (closed) return
        api.mpv_set_property_string(handle, "panscan", String.format(Locale.US, "%.2f", value))
    }

    /**
     * 画面预设 / 自定义调校：映射为 mpv 的 lavfi 滤镜链，与 Anime4K 的 glsl-shaders 互不冲突。
     * eq 负责饱和度/对比度/亮度/gamma，hue 负责色相，colorchannelmixer 负责色温，unsharp 负责锐化。
     * shadowLift 在 mpv 里没有等价项，保持不动。
     */
    fun setPictureProfile(profile: PictureProfile) {
        if (closed) return
        // 默认/全默认参数不挂滤镜：eq 属于软件滤镜，与 hwdec 同时存在会多一次下载/回传，
        // 白白拖慢硬解播放。已经清过了就不重复下发。
        if (profile.isNoOp) {
            if (pictureFilter.isEmpty()) return
            pictureFilter = ""
            api.mpv_set_property_string(handle, "vf", "")
            AppLog.i("echo-mpv picture filter cleared")
            return
        }
        val filters = ArrayList<String>(4)
        filters += "eq=saturation=" + pf(profile.saturation) +
            ":contrast=" + pf(profile.contrast) +
            ":brightness=" + pf(profile.brightness) +
            ":gamma=" + pf(profile.gamma)
        if (abs(profile.hue) > 0.5f) filters += "hue=h=" + pf(profile.hue)
        val red = profile.redGain
        val blue = profile.blueGain
        if (abs(red - 1f) > 0.0001f || abs(blue - 1f) > 0.0001f) {
            filters += "colorchannelmixer=rr=" + pf(red) + ":bb=" + pf(blue)
        }
        if (profile.sharpness > 0f) filters += "unsharp=5:5:" + pf(profile.sharpness)
        val value = "lavfi=[" + filters.joinToString(",") + "]"
        pictureFilter = value
        api.mpv_set_property_string(handle, "vf", value)
        AppLog.i("echo-mpv picture filter=" + value)
    }

    private fun pf(value: Float): String = String.format(Locale.US, "%.3f", value)

    /** 读取音轨/字幕轨列表（逐条读 track-list 的 N 号子属性，规避 node 格式转换）。 */
    fun readTracks(): List<MpvTrack> {
        if (closed) return emptyList()
        val count = MpvLibrary.int64(api, handle, "track-list/count")?.toInt() ?: 0
        if (count <= 0) return emptyList()
        val out = ArrayList<MpvTrack>(count)
        for (i in 0 until count.coerceAtMost(32)) {
            val type = MpvLibrary.string(api, handle, "track-list/$i/type") ?: continue
            val id = MpvLibrary.int64(api, handle, "track-list/$i/id")?.toInt() ?: continue
            val title = MpvLibrary.string(api, handle, "track-list/$i/title").orEmpty()
            val lang = MpvLibrary.string(api, handle, "track-list/$i/lang").orEmpty()
            val selected = MpvLibrary.flag(api, handle, "track-list/$i/selected")
            out.add(MpvTrack(id, type, title, lang, selected))
        }
        return out
    }

    /** 截取当前画面到文件（mpv screenshot 命令）。 */
    fun screenshot(path: String) {
        if (closed) return
        api.mpv_command(handle, MpvLibrary.args("screenshot-to-file", path, "video"))
    }

    fun stop() {
        if (!closed) api.mpv_command(handle, MpvLibrary.args("stop"))
    }

    fun currentVideoSize(): Pair<Int, Int> = videoWidth to videoHeight

    /**
     * 设置 mpv 用户着色器链（`glsl-shaders`，路径列表）。
     * 只在 GPU 渲染模式下生效；空字符串表示关闭。
     */
    fun setGlslShaders(paths: String) {
        if (closed) return
        val code = api.mpv_set_property_string(handle, "glsl-shaders", paths)
        glslShaderCount = if (paths.isBlank()) {
            0
        } else {
            paths.split(java.io.File.pathSeparator).count { it.isNotBlank() }
        }
        glslShadersActive = paths.isNotBlank() && code == 0
        glslShaderError = false
        AppLog.i(
            "echo-mpv glsl-shaders code=$code count=$glslShaderCount path=" +
                if (paths.isBlank()) "<off>" else paths,
        )
    }

    /**
     * 创建渲染宿主：优先 GPU（OpenGL render API，Anime4K 依赖），失败自动回退软件渲染。
     * 返回 null 表示两种 render context 都创建失败（UI 层降级显示错误卡片）。
     */
    fun createRenderHost(sink: MpvFrameSink): MpvRenderHost? {
        if (closed) return null
        val preferGpu = preferGpuRender()
        AppLog.i("echo-mpv render preference: " + if (preferGpu) "gpu" else "software")
        val host = MpvRenderHost(api, handle, sink, preferGpu)
        if (!host.start()) return null
        gpuRenderActive = host.isGpu
        return host
    }

    /** GPU 渲染开关：环境变量优先（排障用），其次读 KV，默认开启。 */
    private fun preferGpuRender(): Boolean {
        val env = System.getenv("AVBOX_GPU_RENDER")
        if (!env.isNullOrBlank()) {
            return env != "0" && !env.equals("false", ignoreCase = true)
        }
        return runCatching { KV.get(KVKeys.DESKTOP_GPU_RENDER, true) }.getOrDefault(true)
    }

    fun snapshot(): MpvSnapshot {
        val positionSec = max(MpvLibrary.double(api, handle, "time-pos") ?: 0.0, 0.0)
        val durationSec = max(MpvLibrary.double(api, handle, "duration") ?: 0.0, 0.0)
        val cachedSec = min(
            max((MpvLibrary.double(api, handle, "demuxer-cache-time") ?: positionSec), positionSec),
            if (durationSec > 0.0) durationSec else Double.MAX_VALUE,
        )
        return MpvSnapshot(
            positionMs = (positionSec * 1000.0).toLong(),
            durationMs = (durationSec * 1000.0).toLong(),
            paused = MpvLibrary.flag(api, handle, "pause"),
            pausedForCache = MpvLibrary.flag(api, handle, "paused-for-cache"),
            eofReached = MpvLibrary.flag(api, handle, "eof-reached"),
            width = MpvLibrary.int64(api, handle, "width")?.toInt() ?: 0,
            height = MpvLibrary.int64(api, handle, "height")?.toInt() ?: 0,
            speed = (MpvLibrary.double(api, handle, "speed") ?: 1.0).toFloat(),
            volume = MpvLibrary.int64(api, handle, "volume")?.toInt() ?: 100,
            voConfigured = MpvLibrary.flag(api, handle, "vo-configured"),
            cachedMs = (cachedSec * 1000.0).toLong(),
            muted = MpvLibrary.flag(api, handle, "mute"),
            subtitleVisible = MpvLibrary.flag(api, handle, "sub-visibility"),
            videoCodec = MpvLibrary.string(api, handle, "video-codec").orEmpty(),
            pixelFormat = MpvLibrary.string(api, handle, "video-params/pixelformat").orEmpty(),
            fps = MpvLibrary.double(api, handle, "container-fps")
                ?: (MpvLibrary.double(api, handle, "estimated-vf-fps") ?: 0.0),
            videoBitrate = MpvLibrary.int64(api, handle, "video-bitrate") ?: 0L,
            primaries = MpvLibrary.string(api, handle, "video-params/primaries").orEmpty(),
            hwdecCurrent = decoderName.orEmpty(),
        )
    }

    fun close() {
        if (closed) return
        closed = true
        running = false
        // 先停播再唤醒：即使事件泵卡在回调里，也不会继续后台解码/出声
        runCatching { api.mpv_command(handle, MpvLibrary.args("stop")) }
        // 事件泵可能阻塞在 mpv_wait_event 里，先唤醒再等它退出
        runCatching { api.mpv_wakeup(handle) }
        val pumpThread = pump
        pump = null
        if (pumpThread != null && pumpThread.isAlive) {
            pumpThread.join(3000L)
            if (pumpThread.isAlive) {
                // 线程仍在使用句柄时 terminate_destroy 会 use-after-free，
                // 宁可放弃本次销毁（由进程退出回收），也不要闪退。
                AppLog.e(TAG, "event pump still alive after 3s, skip terminate_destroy")
                return
            }
        }
        runCatching { api.mpv_terminate_destroy(handle) }
    }

    private fun hwdecValue(): String = if (hwdecEnabled) HWDEC_HARDWARE else HWDEC_SOFTWARE

    // ---------------- 事件泵 ----------------

    private fun startPump() {
        pump = thread(name = "mpv-event-pump", isDaemon = true) { pumpLoop() }
    }

    private fun pumpLoop() {
        var lastSampleAt = 0L
        while (running) {
            val event = try {
                api.mpv_wait_event(handle, EVENT_TIMEOUT_SECONDS)
            } catch (t: Throwable) {
                AppLog.e(TAG, "mpv_wait_event failed", t)
                break
            }
            when (event?.let(MpvLibrary::eventId)) {
                MpvLibrary.EVENT_FILE_LOADED -> {
                    MpvLibrary.int64(api, handle, "width")?.toInt()?.let { videoWidth = it }
                    MpvLibrary.int64(api, handle, "height")?.toInt()?.let { videoHeight = it }
                    safeCallback("onFileLoaded") { listener.onFileLoaded() }
                }
                MpvLibrary.EVENT_PLAYBACK_RESTART -> {
                    MpvLibrary.double(api, handle, "width")?.toInt()?.let { if (it > 0) videoWidth = it }
                    MpvLibrary.double(api, handle, "height")?.toInt()?.let { if (it > 0) videoHeight = it }
                    safeCallback("onPlaybackRestart") { listener.onPlaybackRestart() }
                }
                MpvLibrary.EVENT_LOG_MESSAGE -> {
                    val message = MpvLibrary.eventLogMessage(event!!) ?: continue
                    if (message.second == "error" || message.second == "fatal") {
                        val lower = message.third.lowercase()
                        if ("shader" in lower || "glsl" in lower) glslShaderError = true
                    }
                    if (keepLog(message)) {
                        AppLog.i("echo-mpv-log [${message.second}] ${message.first}: ${message.third.take(300)}")
                    }
                }
                MpvLibrary.EVENT_END_FILE -> {
                    val reason = MpvLibrary.eventEndFileReason(event)
                    safeCallback("onEndFile") { listener.onEndFile(reason, MpvLibrary.eventError(event)) }
                }
                MpvLibrary.EVENT_SHUTDOWN -> {
                    running = false
                    safeCallback("onShutdown") { listener.onShutdown() }
                    return
                }
            }
            val now = System.currentTimeMillis()
            if (now - lastSampleAt < SAMPLE_INTERVAL_MS) continue
            lastSampleAt = now
            decoderName = MpvLibrary.string(api, handle, "hwdec-current")
            safeCallback("onTick") { listener.onTick(snapshot()) }
        }
    }

    /** 回调异常不能带走事件泵：泵一死，进度/结束/错误就全部停摆。 */
    private fun safeCallback(name: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            AppLog.e(TAG, "listener.$name failed", t)
        }
    }

    private fun keepLog(message: Triple<String, String, String>): Boolean {
        val (prefix, level, _) = message
        if (level == "error" || level == "fatal") return true
        return LOG_PREFIXES.any { prefix.startsWith(it) }
    }

    companion object {
        private const val TAG = "MpvKernel"
        private const val EVENT_TIMEOUT_SECONDS = 0.05
        private const val SAMPLE_INTERVAL_MS = 200L
        private const val HWDEC_HARDWARE = "auto-safe"
        private const val HWDEC_SOFTWARE = "no"
        /** 每 1x 前向缓存 32MB / 回退缓存 8MB；默认 3x ≈ 96MB 前向。 */
        private const val DEMUXER_MAX_BYTES_PER_UNIT = 32L * 1024 * 1024
        private const val DEMUXER_MAX_BACK_BYTES_PER_UNIT = 8L * 1024 * 1024

        /** 读取设置页的缓冲倍数（1..10，默认 3）。 */
        private fun bufferTimes(): Int =
            runCatching { KV.get(KVKeys.BUFFER_TIMES, KVKeys.BUFFER_TIMES_DEFAULT) }
                .getOrDefault(KVKeys.BUFFER_TIMES_DEFAULT)
                .coerceIn(1, 10)

        /** 关心的 mpv 日志前缀（其余忽略，避免刷屏）。 */
        private val LOG_PREFIXES = listOf("ffmpeg", "demux", "stream", "tls", "http", "cplayer")

        /**
         * 打开一个播放内核。成功返回实例；libmpv 缺失/初始化失败返回 null。
         * [voOverride] 供无头自检（vo=null）等场景覆盖渲染驱动。
         */
        fun open(
            listener: MpvKernelListener,
            hwdec: Boolean = true,
            voOverride: String? = null,
        ): DesktopMpvPlayer? {
            val api = MpvLibrary.load()
            if (api == null) {
                AppLog.e(TAG, "mpv runtime missing: libmpv-2.dll not found")
                return null
            }
            val handle = api.mpv_create() ?: run {
                AppLog.e(TAG, "mpv_create returned null")
                return null
            }
            // vo=libmpv：无窗口输出，画面经 MpvRenderHost 的 sw 渲染通道交给 Compose
            val options = listOfNotNull(
                "config" to HWDEC_SOFTWARE,
                "terminal" to HWDEC_SOFTWARE,
                "input-default-bindings" to HWDEC_SOFTWARE,
                "input-vo-keyboard" to HWDEC_SOFTWARE,
                "vo" to (voOverride ?: "libmpv"),
                "idle" to "yes",
                "keep-open" to "yes",
                "hwdec" to if (hwdec) HWDEC_HARDWARE else HWDEC_SOFTWARE,
                "cache" to "yes",
                "demuxer-max-bytes" to (DEMUXER_MAX_BYTES_PER_UNIT * bufferTimes()).toString(),
                "demuxer-max-back-bytes" to (DEMUXER_MAX_BACK_BYTES_PER_UNIT * bufferTimes()).toString(),
                "audio-fallback-to-null" to "yes",
                "ytdl" to HWDEC_SOFTWARE,
            )
            options.forEach { (name, value) -> api.mpv_set_option_string(handle, name, value) }
            if (api.mpv_initialize(handle) != 0) {
                AppLog.e(TAG, "mpv_initialize failed")
                api.mpv_terminate_destroy(handle)
                return null
            }
            runCatching { api.mpv_request_log_messages(handle, "info") }
            val player = DesktopMpvPlayer(api, handle, listener, hwdec)
            player.startPump()
            AppLog.i("ready")
            return player
        }
    }
}
