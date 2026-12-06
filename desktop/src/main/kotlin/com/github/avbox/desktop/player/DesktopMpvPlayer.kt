package com.github.avbox.desktop.player

import com.github.avbox.osc.util.AppLog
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
        val start = if (startMs > 0L) String.format(Locale.US, "%.3f", startMs / 1000.0) else "0"
        api.mpv_set_property_string(handle, "start", start)
        val code = api.mpv_command(handle, MpvLibrary.args("loadfile", url))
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
     * 创建 sw 渲染宿主（对齐上游 DesktopMpvKernel.createRenderHost）：
     * 渲染线程把 mpv 帧画进 [sink]，onFrameReady 经 SwingUtilities 回 UI 线程。
     * 返回 null 表示 render context 创建失败（UI 层降级显示错误卡片）。
     */
    fun createRenderHost(sink: MpvFrameSink): MpvRenderHost? {
        if (closed) return null
        val host = MpvRenderHost(api, handle, sink)
        return if (host.start()) host else null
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
        )
    }

    fun close() {
        if (closed) return
        closed = true
        running = false
        pump?.join(1500L)
        pump = null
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
                    listener.onFileLoaded()
                }
                MpvLibrary.EVENT_PLAYBACK_RESTART -> {
                    MpvLibrary.double(api, handle, "width")?.toInt()?.let { if (it > 0) videoWidth = it }
                    MpvLibrary.double(api, handle, "height")?.toInt()?.let { if (it > 0) videoHeight = it }
                    listener.onPlaybackRestart()
                }
                MpvLibrary.EVENT_LOG_MESSAGE -> {
                    val message = MpvLibrary.eventLogMessage(event!!) ?: continue
                    if (keepLog(message)) {
                        AppLog.i("echo-mpv-log [${message.second}] ${message.first}: ${message.third.take(300)}")
                    }
                }
                MpvLibrary.EVENT_END_FILE -> {
                    val reason = MpvLibrary.eventEndFileReason(event!!)
                    listener.onEndFile(reason, MpvLibrary.eventError(event))
                }
                MpvLibrary.EVENT_SHUTDOWN -> {
                    running = false
                    listener.onShutdown()
                    return
                }
            }
            val now = System.currentTimeMillis()
            if (now - lastSampleAt < SAMPLE_INTERVAL_MS) continue
            lastSampleAt = now
            decoderName = MpvLibrary.string(api, handle, "hwdec-current")
            listener.onTick(snapshot())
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
        private const val DEMUXER_MAX_BYTES = "134217728"
        private const val DEMUXER_MAX_BACK_BYTES = "33554432"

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
                "demuxer-max-bytes" to DEMUXER_MAX_BYTES,
                "demuxer-max-back-bytes" to DEMUXER_MAX_BACK_BYTES,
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
