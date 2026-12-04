package com.github.avbox.desktop.player

import com.github.avbox.osc.player.core.KernelPlayerBase
import com.github.avbox.osc.player.core.PlayState
import com.github.avbox.osc.util.AppLog
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * libmpv 播放内核（JNA 直连 client API）。
 *
 * 画面通过 `--wid` 嵌入宿主窗口（Compose Desktop 的 Swing/AWT hwnd/xid）；
 * 事件循环线程把 mpv 事件翻译成 `KernelPlayerBase.Listener` 回调。
 *
 * 运行期需要系统里存在 libmpv（Windows: libmpv-2.dll / Linux: libmpv.so /
 * macOS: libmpv.dylib），缺失时 `MPV.lib` 为 null，所有方法安全空转。
 */
class MpvKernelPlayer : KernelPlayerBase() {

    /** mpv 句柄；create 失败（无 libmpv）时为 null。 */
    private var handle: Pointer? = null

    /** initPlayer 成功后为 true（自检/播放页用来判断初始化是否成功）。 */
    val handleCreated: Boolean get() = handle != null

    private val _state = MutableStateFlow(PlayState.IDLE)
    override val stateFlow: StateFlow<PlayState> = _state.asStateFlow()
    override val playState: PlayState get() = _state.value

    private val running = AtomicBoolean(false)
    private var loadedPath: String? = null
    private val pendingHeaders = mutableMapOf<String, String>()

    @Volatile
    private var speedValue: Float = 1.0f

    @Volatile
    private var loopValue: Boolean = false

    @Volatile
    private var durationValue: Long = 0

    @Volatile
    private var windowHandle: Long = 0

    /** 初始化前的额外 mpv 选项（如 vo=null / ao=null 的无头验证）；在 mpv_initialize 前应用。 */
    var extraOptions: Map<String, String> = emptyMap()

    /** 宿主窗口句柄（Compose Desktop 的 Window.handle 已是平台句柄数值）。 */
    fun setWindowHandle(handle: Long) {
        windowHandle = handle
        val h = this.handle ?: return
        if (handle != 0L) MPV.lib?.mpv_set_option_string(h, "wid", handle.toString())
    }

    override fun initPlayer() {
        val lib = MPV.lib ?: run {
            AppLog.e("mpv lib missing, player disabled")
            return
        }
        if (handle != null) return
        val h = lib.mpv_create() ?: return
        lib.mpv_set_option_string(h, "idle", "yes")
        lib.mpv_set_option_string(h, "input-default-bindings", "no")
        lib.mpv_set_option_string(h, "input-vo-keyboard", "no")
        lib.mpv_set_option_string(h, "osc", "no")
        lib.mpv_set_option_string(h, "ytdl", "no")
        lib.mpv_set_option_string(h, "terminal", "no")
        extraOptions.forEach { (name, value) -> lib.mpv_set_option_string(h, name, value) }
        if (windowHandle != 0L) lib.mpv_set_option_string(h, "wid", windowHandle.toString())
        if (lib.mpv_initialize(h) != 0) {
            AppLog.e("mpv_initialize failed")
            lib.mpv_terminate_destroy(h)
            return
        }
        handle = h
        observe(lib, h)
        startEventLoop(lib, h)
        AppLog.i("mpv player initialized")
    }

    override fun setDataSource(path: String, headers: Map<String, String>?) {
        loadedPath = path
        pendingHeaders.clear()
        headers?.let { pendingHeaders.putAll(it) }
    }

    override fun prepareAsync() {
        val lib = MPV.lib ?: return
        val h = handle ?: return
        val path = loadedPath ?: return
        _state.value = PlayState.PREPARING
        if (pendingHeaders.isNotEmpty()) {
            val headerList = pendingHeaders.entries.joinToString(",") { entry ->
                "\"" + escapeJson(entry.key) + ": " + escapeJson(entry.value) + "\""
            }
            lib.mpv_set_property_string(h, "http-header-fields", "[$headerList]")
        }
        if (!isStartPositionApplied() && startPosition > 0L) {
            lib.mpv_set_property_string(h, "start", (startPosition / 1000.0).toString())
            markStartPositionApplied()
        }
        val args = arrayOf("loadfile", path, "replace", null as String?)
        lib.mpv_command(h, args)
    }

    override fun start(): Boolean {
        val lib = MPV.lib ?: return false
        val h = handle ?: return false
        lib.mpv_command(h, arrayOf("set", "pause", "no", null))
        return true
    }

    override fun pause(): Boolean {
        val lib = MPV.lib ?: return false
        val h = handle ?: return false
        lib.mpv_command(h, arrayOf("set", "pause", "yes", null))
        return true
    }

    override fun stop(): Boolean {
        val lib = MPV.lib ?: return false
        val h = handle ?: return false
        lib.mpv_command(h, arrayOf("stop", null))
        return true
    }

    override fun seekTo(time: Long) {
        val lib = MPV.lib ?: return
        val h = handle ?: return
        lib.mpv_command(h, arrayOf("seek", (time / 1000.0).toString(), "absolute", null))
    }

    override fun reset() {
        if (keepRenderViewOnReset()) return
        val lib = MPV.lib ?: return
        val h = handle ?: return
        lib.mpv_command(h, arrayOf("stop", null))
        _state.value = PlayState.IDLE
        loadedPath = null
        durationValue = 0
    }

    override fun release() {
        running.set(false)
        val lib = MPV.lib ?: return
        val h = handle ?: return
        handle = null
        lib.mpv_terminate_destroy(h)
    }

    override val isPlaying: Boolean
        get() = _state.value == PlayState.PLAYING || _state.value == PlayState.BUFFERING

    override val currentPosition: Long
        get() = doubleProperty("playback-time")?.let { (it * 1000).toLong() } ?: 0L

    override val duration: Long
        get() = durationValue

    override val bufferedPercentage: Int
        get() = doubleProperty("cache-buffering-state")?.toInt() ?: 0

    override fun setVolume(leftVolume: Float, rightVolume: Float) {
        val lib = MPV.lib ?: return
        val h = handle ?: return
        val avg = ((leftVolume + rightVolume) / 2f).coerceIn(0f, 1f)
        lib.mpv_set_property_string(h, "volume", (avg * 100).toInt().toString())
    }

    override fun setLooping(isLooping: Boolean) {
        loopValue = isLooping
    }

    override fun setOptions() {
        // 桌面端默认选项在 initPlayer 里已设置
    }

    override fun setSpeed(speed: Float) {
        speedValue = speed
        val lib = MPV.lib ?: return
        val h = handle ?: return
        lib.mpv_set_property_string(h, "speed", speed.toString())
    }

    override val speed: Float get() = speedValue

    override val tcpSpeed: Long
        get() = doubleProperty("cache-speed")?.toLong() ?: 0L

    // ------------------------------------------------------------------
    // 事件循环
    // ------------------------------------------------------------------

    private fun observe(lib: CLibMpv, h: Pointer) {
        // MPV_FORMAT_STRING = 1
        listOf("duration", "pause", "idle-active", "eof-reached", "cache-buffering-state")
            .forEach { lib.mpv_observe_property(h, 0, it, 1) }
    }

    private fun startEventLoop(lib: CLibMpv, h: Pointer) {
        running.set(true)
        thread(name = "mpv-event-loop", isDaemon = true) {
            while (running.get()) {
                val event = lib.mpv_wait_event(h, 0.5) ?: continue
                val eventId = event.getInt(0)
                when (eventId) {
                    EVENT_FILE_LOADED -> onFileLoaded()
                    EVENT_PLAYBACK_RESTART -> onPlaybackRestart()
                    EVENT_END_FILE -> onEndFile(event)
                    EVENT_PROPERTY_CHANGE -> onPropertyChange(event)
                    EVENT_SHUTDOWN -> break
                }
            }
        }
    }

    private fun onFileLoaded() {
        durationValue = (doubleProperty("duration") ?: 0.0).let { (it * 1000).toLong() }
        playerEventListener?.onPrepared()
        playerEventListener?.onVideoSizeChanged(
            doubleProperty("width")?.toInt() ?: 0,
            doubleProperty("height")?.toInt() ?: 0,
        )
        setStateUnlessError(PlayState.PREPARED)
    }

    private fun onPlaybackRestart() {
        setStateUnlessError(PlayState.PLAYING)
        playerEventListener?.onInfo(KernelPlayerBase.MEDIA_INFO_RENDERING_START, 0)
    }

    private fun onEndFile(event: Pointer) {
        // mpv_event { int event_id; int error; uint64 reply_userdata; void *data; }
        // → data 在偏移 16，指向 mpv_event_end_file { int reason; int error; ... }
        val data = event.getPointer(16) ?: return
        val reason = data.getInt(0)
        when (reason) {
            END_FILE_REASON_EOF -> {
                setStateUnlessError(PlayState.COMPLETED)
                playerEventListener?.onCompletion()
            }
            END_FILE_REASON_ERROR -> {
                _state.value = PlayState.ERROR
                playerEventListener?.onError()
            }
            else -> Unit
        }
    }

    private fun onPropertyChange(event: Pointer) {
        // mpv_event.data → mpv_event_property { const char* name; mpv_format format; void* data; }
        // 结构体字段本身是指针：先 getPointer 解引用，再 getString 读内容
        val prop = event.getPointer(16) ?: return
        val name = prop.getPointer(0)?.getString(0) ?: return
        val format = prop.getInt(8)
        // STRING 格式：data 是 char**（与 mpv_get_property 的出参同类），字符串在 *data
        val raw = prop.getPointer(16)?.getPointer(0)?.getString(0)
        if (System.getenv("AVBOX_MPV_DEBUG") != null) {
            println(
                "[mpv-debug] property change: name=" + name + " fmt=" + format + " raw=" + raw
                    + " evHex=" + hex(event.getByteArray(0, 32))
                    + " propHex=" + hex(prop.getByteArray(0, 24)),
            )
        }
        when (name) {
            "pause" -> {
                val paused = raw == "yes"
                setStateUnlessError(if (paused) PlayState.PAUSED else PlayState.PLAYING)
                playerEventListener?.onKernelPlayStateChanged()
            }
            "idle-active" -> {
                val idle = raw == "yes"
                if (idle && _state.value != PlayState.IDLE) {
                    _state.value = PlayState.IDLE
                    playerEventListener?.onKernelPlayStateChanged()
                }
            }
            "duration" -> {
                durationValue = (raw?.toDoubleOrNull() ?: 0.0).let { (it * 1000).toLong() }
            }
            "cache-buffering-state" -> {
                val pct = raw?.toDoubleOrNull()?.toInt() ?: 0
                if (pct in 1..99) {
                    if (_state.value == PlayState.PLAYING) {
                        _state.value = PlayState.BUFFERING
                        playerEventListener?.onInfo(KernelPlayerBase.MEDIA_INFO_BUFFERING_START, 0)
                    }
                } else if (_state.value == PlayState.BUFFERING) {
                    _state.value = PlayState.PLAYING
                    playerEventListener?.onInfo(KernelPlayerBase.MEDIA_INFO_BUFFERING_END, 0)
                }
            }
        }
    }

    private fun setStateUnlessError(target: PlayState) {
        if (_state.value != PlayState.ERROR) _state.value = target
    }

    private fun hex(bytes: ByteArray): String =
        bytes.joinToString(" ") { "%02x".format(it) }

    private fun doubleProperty(name: String): Double? {
        val lib = MPV.lib ?: return null
        val h = handle ?: return null
        val value = lib.mpv_get_property_string(h, name) ?: return null
        return try {
            value.getString(0)?.toDoubleOrNull()
        } finally {
            MPV.lib?.mpv_free(value)
        }
    }

    private fun escapeJson(raw: String): String =
        raw.replace("\\", "\\\\").replace("\"", "\\\"")

    companion object {
        private const val EVENT_SHUTDOWN = 1
        private const val EVENT_FILE_LOADED = 8
        private const val EVENT_END_FILE = 7
        private const val EVENT_PLAYBACK_RESTART = 21
        private const val EVENT_PROPERTY_CHANGE = 22

        private const val END_FILE_REASON_EOF = 0
        private const val END_FILE_REASON_STOP = 2
        private const val END_FILE_REASON_ERROR = 4
    }
}

/**
 * libmpv client API 的 JNA 映射（仅本内核用到的那一小部分）。
 * 结构体均按 C 布局手工偏移读取，避免 JNA Structure 的内存拷贝。
 */
interface CLibMpv : Library {

    fun mpv_create(): Pointer?

    fun mpv_initialize(handle: Pointer): Int

    fun mpv_terminate_destroy(handle: Pointer)

    fun mpv_set_option_string(handle: Pointer, name: String, data: String): Int

    fun mpv_command(handle: Pointer, args: Array<String?>): Int

    fun mpv_set_property_string(handle: Pointer, name: String, data: String): Int

    fun mpv_get_property_string(handle: Pointer, name: String): Pointer?

    fun mpv_observe_property(handle: Pointer, replyUserdata: Long, name: String, format: Int): Int

    fun mpv_wait_event(handle: Pointer, timeout: Double): Pointer?

    fun mpv_free(data: Pointer)

    /** 独立持有引用，避免 Native 库被 GC 回收。 */
    object Holder {
        val lib: CLibMpv? = load()

        /** 依次尝试 `mpv`（=mpv.dll）与 `libmpv-2`（官方 dev 包的文件名）。 */
        private fun load(): CLibMpv? =
            listOf("mpv", "libmpv-2").firstNotNullOfOrNull { name ->
                runCatching { Native.load(name, CLibMpv::class.java) }.getOrNull()
            }
    }
}

private object MPV {
    val lib: CLibMpv? get() = CLibMpv.Holder.lib
}
