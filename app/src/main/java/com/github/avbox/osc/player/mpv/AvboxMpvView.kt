package com.github.avbox.osc.player.mpv

import android.content.Context
import android.view.SurfaceHolder
import `is`.xyz.mpv.BaseMPVView
import `is`.xyz.mpv.MPVLib
import `is`.xyz.mpv.MPVLib.MpvFormat

/**
 * AVBox 侧的 mpv 渲染视图：只负责「把 libmpv 初始化 + 把属性/事件/日志转发给内核」。
 *
 * 手势、菜单、选台等全部留在共享的播放页层，不走这里（区别于 mpv-android 的 MPVView）。
 */
class AvboxMpvView(context: Context) : BaseMPVView(context, null) {

    interface Host {
        fun onMpvProperty(name: String, value: Any?)

        fun onMpvEvent(eventId: Int)

        /** libmpv 的 msg-level=warn 日志；错误分类与 HTTP 状态从这里取。 */
        fun onMpvLog(prefix: String, level: Int, text: String) {}

        /** Surface 已实际挂到 mpv 上；可安全下发 loadfile。 */
        fun onSurfaceReady() {}
    }

    var host: Host? = null

    private var softDecode = false

    private var tlsCaFile: String? = null

    /**
     * 本次起播要用的 HTTP 代理（`http://127.0.0.1:<mixed-port>`），为空表示直连。
     *
     * 由 [MpvKernelPlayer] 在 attach 前写入：`http-proxy` 属于 init-only 选项，
     * 必须在 `MPVLib.init` 之前设好，运行期再改对已建好的网络栈无效。
     */
    var httpProxy: String? = null

    var isInitialized = false
        private set

    /**
     * Surface 是否已挂到当前 mpv 实例上。
     *
     * libmpv 初始化 android VO 时拿不到 surface 会直接 fatal（Missing surface pointer），
     * 之后不会因为 surface 晚到而自动重试，所以 loadfile 必须等它为 true。
     */
    @Volatile
    var surfaceReady = false
        private set

    /** 必须在第一次 loadfile 之前调用；重复调用无副作用。 */
    fun start(configDir: String, cacheDir: String, soft: Boolean, caFile: String? = null) {
        if (isInitialized) return
        softDecode = soft
        tlsCaFile = caFile
        initialize(configDir, cacheDir)
        isInitialized = true
        // initialize() 里才注册 SurfaceHolder 回调：若此刻 surface 已经创建好，
        // surfaceCreated/surfaceChanged 不会再补发，mpv 既拿不到 surface 也没有尺寸，
        // 表现为黑屏或画面按上次的窗口尺寸错位。这里补一次 attach + 尺寸同步。
        val surface = holder.surface
        if (surface != null && surface.isValid) {
            surfaceReady = runCatching { MPVLib.attachSurface(surface) }.isSuccess
            runCatching { MPVLib.setOptionString("force-window", "yes") }
            runCatching { MPVLib.setPropertyString("vo", MpvOptions.VO) }
        } else {
            surfaceReady = false
        }
        syncSurfaceSize("start")
        // attach 那一刻视图还没上屏/没测量（width=0）时 sync 会静默跳过，
        // 而 surface 回调在小窗/内核重建时序下可能不带尺寸 → mpv 拿 0x0 视口渲染 = 有声无画。
        // 等首次真实布局再补一次，保证新核心一定收到窗口尺寸。
        if (width <= 0 || height <= 0) resyncOnLayout("start")
    }

    /** 等视图测出真实尺寸后补一次 [syncSurfaceSize]；没测好就等下一次布局。 */
    private fun resyncOnLayout(stage: String) {
        val listener = object : android.view.View.OnLayoutChangeListener {
            override fun onLayoutChange(
                v: android.view.View,
                l: Int,
                t: Int,
                r: Int,
                b: Int,
                ol: Int,
                ot: Int,
                or2: Int,
                ob: Int,
            ) {
                if (width <= 0 || height <= 0) return
                v.removeOnLayoutChangeListener(this)
                syncSurfaceSize(stage)
            }
        }
        addOnLayoutChangeListener(listener)
    }

    /**
     * 把当前视图尺寸写给 mpv 的 android VO。
     *
     * `BaseMPVView` 只在 surfaceChanged 里上报，但小窗 → 全屏这类「视图重挂载」不一定
     * 触发 surfaceChanged（surface 可能被复用），mpv 会按旧尺寸排版 → 画面偏到一边或被裁。
     * 每次尺寸变化都同步一次，保证收敛到真实尺寸。
     */
    private var lastSurfaceSize: String? = null

    /**
     * 画中画状态下**不要**把窗口尺寸喂给 mpv。
     *
     * 进 PiP 时系统是按图层把 SurfaceView 整体缩放，底层缓冲区仍是进 PiP 前的全屏尺寸；
     * 若此时把 surfaceChanged 报的小尺寸写给 `android-surface-size`，mpv 会用这个尺寸去做
     * 视口，于是「小视口渲染进大缓冲区」再被合成器缩放一次，画面缩成左下角一小块（双重缩放）。
     * 保持全屏尺寸让 mpv 照常整屏渲染、由合成器缩小，才是正确结果。
     *
     * 状态由宿主（Activity 的 onPictureInPictureModeChanged）显式告知：
     * 依赖 `Activity.isInPictureInPictureMode` 探测在部分机型/时序上不可靠。
     */
    @Volatile
    var pipMode: Boolean = false

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (pipMode) {
            com.github.avbox.osc.util.AppLog.i(
                "echo-mpv-surface-keep[pip] report=${width}x$height keep=$lastSurfaceSize",
            )
            // mpv 继续按全屏尺寸出帧，合成器负责缩小；这里**不要**重建 VO，
            // 否则会丢掉当前帧，小窗要等下一个关键帧才恢复（表现为几秒黑屏）。
            return
        }
        com.github.avbox.osc.util.AppLog.i(
            "echo-mpv-surface changed ${width}x$height view=${this.width}x${this.height}",
        )
        if (width <= 0 || height <= 0) {
            // 小窗/窗口动画期间可能回调 0x0：写进 mpv 会把视口清成 0（有声无画），
            // 这里丢弃该值，等视图真实布局后再补。
            resyncOnLayout("surface-0")
            return
        }
        super.surfaceChanged(holder, format, width, height)
        lastSurfaceSize = "${width}x$height"
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        com.github.avbox.osc.util.AppLog.i(
            "echo-mpv-surface created valid=${holder.surface?.isValid} view=${width}x$height",
        )
        super.surfaceCreated(holder)
        surfaceReady = true
        // surface 已就绪但尺寸回调可能缺失/晚到：按视图真实尺寸兜底同步一次。
        syncSurfaceSize("created")
        // 起播被 surface 未就绪挡下时，在这里补发 loadfile
        host?.onSurfaceReady()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        com.github.avbox.osc.util.AppLog.i("echo-mpv-surface destroyed view=${width}x$height")
        surfaceReady = false
        super.surfaceDestroyed(holder)
    }

    /**
     * 只在「表面回调可能丢失」的时机（start / showSurface）补同步。
     *
     * 不要在 onSizeChanged 里写：那一刻布局刚算完、Surface 缓冲区往往还没 resize，
     * 提前按视图尺寸设 `android-surface-size` 会让 mpv 用错位的视口渲染
     * （小窗/旋转过程中表现为画面缩在角落或整块黑）。尺寸的真源仍然是 surfaceChanged。
     */
    fun syncSurfaceSize(stage: String = "size") {
        if (!isInitialized) return
        if (pipMode) return
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return
        runCatching { MPVLib.setPropertyString("android-surface-size", "${w}x$h") }
        if (lastSurfaceSize != "${w}x$h") {
            lastSurfaceSize = "${w}x$h"
            com.github.avbox.osc.util.AppLog.i("echo-mpv-surface-size[$stage] ${w}x$h")
        }
    }

    override fun initOptions() {
        MpvOptions.applyInit(softDecode, tlsCaFile, isLive(), httpProxy)
    }

    override fun postInitOptions() {
        MpvOptions.applyPostInit()
    }

    override fun observeProperties() {
        MPVLib.addObserver(observer)
        MPVLib.addLogObserver(logObserver)
        // 时间轴
        observe("time-pos", MpvFormat.MPV_FORMAT_DOUBLE)
        observe("duration", MpvFormat.MPV_FORMAT_DOUBLE)
        observe("pause", MpvFormat.MPV_FORMAT_FLAG)
        observe("idle-active", MpvFormat.MPV_FORMAT_FLAG)
        observe("eof-reached", MpvFormat.MPV_FORMAT_FLAG)
        observe("core-idle", MpvFormat.MPV_FORMAT_FLAG)
        observe("paused-for-cache", MpvFormat.MPV_FORMAT_FLAG)
        observe("seeking", MpvFormat.MPV_FORMAT_FLAG)
        // 缓冲
        observe("cache-buffering-state", MpvFormat.MPV_FORMAT_DOUBLE)
        observe("demuxer-cache-time", MpvFormat.MPV_FORMAT_DOUBLE)
        observe("cache-speed", MpvFormat.MPV_FORMAT_DOUBLE)
        // 视频参数
        observe("dwidth", MpvFormat.MPV_FORMAT_INT64)
        observe("dheight", MpvFormat.MPV_FORMAT_INT64)
        observe("video-params/w", MpvFormat.MPV_FORMAT_INT64)
        observe("video-params/h", MpvFormat.MPV_FORMAT_INT64)
        observe("video-params/rotate", MpvFormat.MPV_FORMAT_INT64)
        observe("video-params/aspect", MpvFormat.MPV_FORMAT_DOUBLE)
        observe("video-params/pixelformat", MpvFormat.MPV_FORMAT_STRING)
        observe("video-params/primaries", MpvFormat.MPV_FORMAT_STRING)
        observe("video-params/gamma", MpvFormat.MPV_FORMAT_STRING)
        observe("video-params/sig-peak", MpvFormat.MPV_FORMAT_DOUBLE)
        observe("video-codec", MpvFormat.MPV_FORMAT_STRING)
        observe("video-format", MpvFormat.MPV_FORMAT_STRING)
        observe("estimated-vf-fps", MpvFormat.MPV_FORMAT_DOUBLE)
        observe("frame-drop-count", MpvFormat.MPV_FORMAT_INT64)
        observe("decoder-frame-drop-count", MpvFormat.MPV_FORMAT_INT64)
        observe("hwdec-current", MpvFormat.MPV_FORMAT_STRING)
        observe("vo-configured", MpvFormat.MPV_FORMAT_FLAG)
        // 音频参数
        observe("audio-codec-name", MpvFormat.MPV_FORMAT_STRING)
        observe("audio-params/channel-count", MpvFormat.MPV_FORMAT_INT64)
        observe("audio-params/samplerate", MpvFormat.MPV_FORMAT_INT64)
        observe("audio-bitrate", MpvFormat.MPV_FORMAT_DOUBLE)
        observe("video-bitrate", MpvFormat.MPV_FORMAT_DOUBLE)
        // 播放参数与轨道
        observe("speed", MpvFormat.MPV_FORMAT_DOUBLE)
        observe("volume", MpvFormat.MPV_FORMAT_DOUBLE)
        observe("aid", MpvFormat.MPV_FORMAT_INT64)
        observe("vid", MpvFormat.MPV_FORMAT_INT64)
        observe("sid", MpvFormat.MPV_FORMAT_INT64)
        observe("secondary-sid", MpvFormat.MPV_FORMAT_INT64)
        observe("track-list/count", MpvFormat.MPV_FORMAT_INT64)
        observe("sub-delay", MpvFormat.MPV_FORMAT_DOUBLE)
    }

    private fun observe(name: String, format: Int) {
        MPVLib.observeProperty(name, format)
    }

    private val observer = object : MPVLib.EventObserver {

        override fun eventProperty(property: String) {
            host?.onMpvProperty(property, null)
        }

        override fun eventProperty(property: String, value: Long) {
            host?.onMpvProperty(property, value)
        }

        override fun eventProperty(property: String, value: Boolean) {
            host?.onMpvProperty(property, value)
        }

        override fun eventProperty(property: String, value: String) {
            host?.onMpvProperty(property, value)
        }

        override fun eventProperty(property: String, value: Double) {
            host?.onMpvProperty(property, value)
        }

        override fun event(eventId: Int) {
            host?.onMpvEvent(eventId)
        }
    }

    private val logObserver = object : MPVLib.LogObserver {
        override fun logMessage(prefix: String, level: Int, text: String) {
            host?.onMpvLog(prefix, level, text)
        }
    }

    /** 运行期改属性（hwdec / speed / volume / sid ...），不存在的属性由 mpv 忽略。 */
    fun setProperty(name: String, value: String) {
        if (!isInitialized) return
        runCatching { MPVLib.setPropertyString(name, value) }
    }

    fun setPropertyInt(name: String, value: Int) {
        if (!isInitialized) return
        runCatching { MPVLib.setPropertyInt(name, value) }
    }

    fun setPropertyDouble(name: String, value: Double) {
        if (!isInitialized) return
        runCatching { MPVLib.setPropertyDouble(name, value) }
    }

    fun setPropertyFlag(name: String, value: Boolean) {
        if (!isInitialized) return
        runCatching { MPVLib.setPropertyBoolean(name, value) }
    }

    fun command(vararg args: String) {
        if (!isInitialized) return
        runCatching { MPVLib.command(args) }
    }

    fun getString(name: String): String? = runCatching { MPVLib.getPropertyString(name) }.getOrNull()

    fun getInt(name: String): Int? = runCatching { MPVLib.getPropertyInt(name) }.getOrNull()

    fun getDouble(name: String): Double? = runCatching { MPVLib.getPropertyDouble(name) }.getOrNull()

    fun getFlag(name: String): Boolean? = runCatching { MPVLib.getPropertyBoolean(name) }.getOrNull()

    fun stop() {
        if (!isInitialized) return
        MPVLib.removeObserver(observer)
        MPVLib.removeLogObserver(logObserver)
        isInitialized = false
        surfaceReady = false
        destroy()
    }

    /**
     * SurfaceView 没有"退场"能力：停播后它会一直显示最后一帧（浮在详情页上变黑板）。
     * 停播/离开页面时必须显式隐藏，起播前再显示。
     */
    fun hideSurface() {
        visibility = android.view.View.INVISIBLE
    }

    /**
     * 重新上屏。除了置 VISIBLE，还要把 vo 恢复成 gpu：
     * [BaseMPVView.surfaceDestroyed] 会把 vo 置 null，若 surface 未被销毁重建就没有回调再拉回来。
     *
     * 只在 surface 已挂载时才恢复 vo：surface 未挂就恢复 vo 会逼 VO 在空指针上初始化，
     * 报 `Missing surface pointer` 后当次有声无画（未挂载时由 [ensureSurfaceAttached] / surfaceCreated 负责恢复）。
     */
    fun showSurface() {
        visibility = android.view.View.VISIBLE
        if (isInitialized && surfaceReady) {
            runCatching {
                MPVLib.setOptionString("force-window", "yes")
                MPVLib.setPropertyString("vo", MpvOptions.VO)
            }
            syncSurfaceSize("show")
        }
    }

    /**
     * 内核主动 detach 过 surface（vo=null + MPVLib.detachSurface），但 SurfaceView 自身
     * 没有销毁，`surfaceCreated` 不会再回调。这里显式同步状态，避免下次 loadfile 时
     * mpv 拿到空 surface 指针（vo/gpu/android: Missing surface pointer）。
     */
    fun markSurfaceDetached() {
        surfaceReady = false
    }

    /**
     * 确保当前 mpv 实例挂上了有效 surface；能立即挂上返回 true。
     * surface 真不存在时返回 false，交给 surfaceCreated → onSurfaceReady 再试。
     *
     * [force] 用于 VO 初始化失败后的自愈：忽略 surfaceReady 直接对当前 holder.surface 重挂一次，
     * 覆盖「Java 侧认为已挂、native 侧 VO 却拿不到指针」的失配态。
     */
    fun ensureSurfaceAttached(force: Boolean = false): Boolean {
        if (!isInitialized) return false
        if (surfaceReady && !force) return true
        val surface = holder.surface
        if (surface == null || !surface.isValid) {
            surfaceReady = false
            return false
        }
        surfaceReady = runCatching {
            MPVLib.attachSurface(surface)
            MPVLib.setOptionString("force-window", "yes")
            MPVLib.setPropertyString("vo", MpvOptions.VO)
        }.isSuccess
        if (surfaceReady) syncSurfaceSize("re-attach")
        return surfaceReady
    }

    private fun isLive(): Boolean = runCatching {
        com.github.avbox.osc.util.KV.get(com.github.avbox.osc.util.KVKeys.PLAYER_IS_LIVE, false)
    }.getOrDefault(false)
}
