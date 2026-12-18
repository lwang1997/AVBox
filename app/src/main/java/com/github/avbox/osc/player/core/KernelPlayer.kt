package com.github.avbox.osc.player.core

import android.view.Surface
import android.view.SurfaceHolder
import androidx.media3.common.text.Cue
import androidx.media3.common.Effect

/**
 * Android 播放内核契约。
 *
 * 平台无关部分（起播位置、状态机、轨道读写、时间轴）在 [KernelPlayerBase]；
 * 这里补上「渲染表面 + 播放页真正依赖的扩展能力面」，使得播放页、信息面板、字幕、
 * 重试阶梯都不必知道背后是 Media3 还是 libmpv。
 *
 * 所有扩展能力都给了默认实现：新增能力不会强逼每个内核改代码，
 * 不支持的内核保持「未知/空」即可，调用方按中性值降级显示。
 *
 * 约束（门禁 `udf_gate`）：这里只能用 `open val` + 默认 getter，不能用可变的 `open` 属性，
 * 否则子类会写出可变的覆写形式而被门禁拦下。
 */
abstract class KernelPlayer : KernelPlayerBase(), KernelErrorSource, PictureEffectHost {

    // ---- 渲染表面 ----

    abstract fun setSurface(surface: Surface?)

    abstract fun setDisplay(holder: SurfaceHolder?)

    open fun clearDisplay() {
        setSurface(null)
    }

    abstract fun detachVideoSurface()

    /**
     * 播放容器被重新挂入窗口后调用（页面重进、小窗↔全屏摘挂）。
     *
     * 与 [detachVideoSurface] 对称：摘除时内核可能隐藏了渲染视图（SurfaceView 隐藏后
     * 不会再收到 surfaceCreated），重挂时必须主动恢复，否则 surface 永不重建、
     * 画面停在无输出状态（有声无画）。EXO 的视图不隐藏、靠 SurfaceHolder 回调自愈，
     * 默认空实现即可。
     */
    open fun onVideoWindowAttached() {}

    // ---- 渲染几何 ----

    /**
     * 覆盖画面宽高比（`null` 表示跟随片源）。
     *
     * 播放页的裁剪/拉伸档位最终落到这里：EXO 走 `AspectRatioFrameLayout` 的 resizeMode，
     * libmpv 走 `video-aspect-override` + `panscan`。
     */
    open fun setVideoAspectOverride(aspect: Float) {}

    /** 画面旋转角度（0/90/180/270）。 */
    open fun setVideoRotation(degree: Int) {}

    /** 画面特效画布尺寸（滤镜链按此尺寸构建）；不支持的实现忽略即可。 */
    open fun setEffectCanvasSize(width: Int, height: Int) {}

    /** 把渲染输出的真实像素尺寸回传给内核（用于帧率匹配、特效画布对齐）。 */
    open fun notifyVideoOutputResolution(width: Int, height: Int) {}

    // ---- 媒体信息与自省 ----

    /** 当前媒体信息快照；调用方不得假设字段齐全，未知字段为 0/null/空串。 */
    open fun mediaInfo(): KernelMediaInfo = KernelMediaInfo()

    /** 选中视频轨的 MIME；null 表示拿不到（重试阶梯用它判断编码，不能依赖 Media3 类型）。 */
    open fun selectedVideoMimeType(): String? = null

    /** 实际选中的视频解码器名；空串表示未知。 */
    open fun videoDecoderName(): String = ""

    /** 该解码器属于硬解还是软解。 */
    open fun videoDecodeKind(): PlayerDecodeKind = PlayerDecodeKind.UNKNOWN

    /** 音频渲染器名；null 表示未知。 */
    open fun audioRendererName(): String? = null

    /** 累计丢帧数。 */
    open fun droppedFrames(): Long = 0L

    /** 累计卡顿次数。 */
    open fun rebufferCount(): Int = 0

    /** 实测帧率；0 表示尚未采样。 */
    open fun measuredFrameRate(): Float = 0f

    /** 触发一次帧率采样（信息面板每次刷新时调用）。 */
    open fun sampleFrameRate() {}

    /** 开关帧率跟踪（部分内核需要主动监听 `onFrameMetadata` 才能算实测帧率）。 */
    open fun setFrameRateTracking(enabled: Boolean) {}

    override fun isPictureEffectsActive(): Boolean = false

    override fun redrawVideoFrame() {}

    override fun applyVideoEffects(effects: List<Effect>) {}

    override fun isPictureHdrSource(): Boolean = false

    /** 是否走隧道模式（音视频同步交由硬件管线，仅少数硬解路径支持）。 */
    open val isTunnelingEnabled: Boolean get() = false

    // ---- 字幕与轨道 ----

    /**
     * 是否支持自定义字幕 cue 渲染。
     *
     * true：内核把 cue 交给播放页自己画（EXO 路径）；
     * false：内核自己渲染字幕（libmpv 内嵌 libass），播放页不要再叠一层。
     */
    open val cueRenderSupported: Boolean get() = true

    /** 挂/摘 cue 监听；仅在 [cueRenderSupported] 为 true 时有意义。 */
    open fun setOnCuesListener(listener: CuesListener?) {}

    /** 字幕延迟微调（毫秒）。 */
    open fun setInternalSubtitleDelay(milliseconds: Int) {}

    /**
     * 重新下发字幕样式（颜色 / 字号 / 位置）。
     *
     * 由内核自己画字幕的实现需要它：样式存在 KV 里，播放页改完只会刷新自己的
     * cue 视图，自渲染内核必须在这里重新读 KV 并落到自己的渲染参数上，
     * 否则 libmpv 内核下改字号/颜色完全不生效。EXO 侧由播放页直接操作 SubtitleView，留空即可。
     */
    open fun refreshSubtitleStyle() {}

    /** 切换轨道（音频/视频/字幕统一入口）。 */
    open fun selectTrack(track: TrackInfoBean?) {
        setTrack(track)
    }

    /** 按轨道记忆恢复选择；不支持的实现留空。 */
    open fun restoreTracks() {}

    /** 选中默认字幕轨（片源自带的第一个字幕）。 */
    open fun loadDefaultSubtitleTrack() {}

    /** 确保有字幕轨被选中（没有默认轨时挑一个）。 */
    open fun ensureSubtitleTrackSelected() {}

    /** 挂载外部字幕文件。 */
    open fun addExternalSubtitle(path: String, select: Boolean, title: String?) {}

    /** 内容标识，用于缓存键/统计区分。 */
    open fun setContentKey(key: String?) {}

    // ---- 缓存与并发 ----

    /** 开关磁盘缓存。 */
    open fun setUseDiskCache(enabled: Boolean) {}

    /**
     * 是否支持并行预加载下一集。
     *
     * libmpv 是进程级单实例，第二路起播会互相踩，因此返回 false。
     */
    open val supportsParallelPreload: Boolean get() = true

    // ---- 解码器观察 ----

    private var codecObserverRef: VideoCodecObserver? = null

    /** 注册解码器观察者（null 摘除）。用 setter 而非 `open var`，规避 `udf_gate`。 */
    open fun setVideoCodecObserver(observer: VideoCodecObserver?) {
        codecObserverRef = observer
    }

    protected val codecObserver: VideoCodecObserver?
        get() = codecObserverRef

    /** 供子类上报解码器变化。 */
    protected fun notifyVideoCodecChanged(observer: VideoCodecObserver?) {
        codecObserverRef = observer
    }

    /** 中性 cue 监听：避免整个播放栈依赖某一个内核的嵌套接口。 */
    fun interface CuesListener {
        fun onCues(cues: List<Cue>)
    }
}
