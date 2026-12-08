package com.github.avbox.osc.player.mpv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.view.View
import `is`.xyz.mpv.MPVLib
import com.github.avbox.osc.player.core.KernelPlayer
import com.github.avbox.osc.player.host.PlayerRenderView
import com.github.avbox.osc.player.host.PlayerRenderViewFactory
import com.github.avbox.osc.player.host.RenderMeasure
import com.github.avbox.osc.player.host.ScreenScale

/**
 * mpv 渲染接缝：把 [AvboxMpvView] 挂到共享播放页的视图槽里。
 *
 * mpv 自己完成缩放（vo=gpu），但「画面比例 / 裁剪」在 EXO 侧是渲染视图的职责，
 * 这里转换成 mpv 的 `video-aspect-override` + `panscan`，保持同一套缩放选项语义。
 * 截图优先走 libmpv 的 grabThumbnail（不受系统 Surface 截图限制）。
 */
class MpvRenderView(private val context: Context) : PlayerRenderView {

    private val mpvView = AvboxMpvView(context)

    private var kernel: MpvKernelPlayer? = null

    private var scaleType: Int = ScreenScale.DEFAULT

    init {
        // attach 那一刻视图还没测量，宽高是 0x0：缩放模式里"铺满"要按真实尺寸算，
        // 布局变化后再对齐一次，同时留一条几何探针便于排查画面不居中。
        mpvView.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
            applyScale()
            kernel?.logGeometry("layout ${r - l}x${b - t}")
        }
    }

    override fun attachToPlayer(player: KernelPlayer) {
        val target = player as? MpvKernelPlayer ?: return
        kernel = target
        target.attachView(mpvView)
        applyScale()
    }

    override fun setVideoSize(videoWidth: Int, videoHeight: Int) = Unit

    override fun setVideoRotation(degree: Int) {
        kernel?.setVideoRotation(degree)
    }

    override fun setScaleType(scaleType: Int) {
        this.scaleType = scaleType
        applyScale()
    }

    private fun applyScale() {
        kernel?.applyScreenScale(scaleType, mpvView.width, mpvView.height)
    }

    override fun getView(): View = mpvView

    /**
     * 视频内容矩形：mpv 视图铺满容器（mpv 自己做缩放/letterbox），视图矩形 ≠ 视频矩形。
     * 这里用与 EXO 的 [EngineSurfaceRenderView.onMeasure] 完全相同的 RenderMeasure 口径
     * 换算，保证 DetailScreen 小窗盒子、PlayerSurfaceHost 拿到的 rect 与 EXO 内核一致。
     * mpv 的 dwidth/dheight 已含旋转，rotation 传 0。视频尺寸未知时返回 null（退回视图矩形）。
     */
    override fun contentRect(): Rect? {
        val view = mpvView
        val w = view.width
        val h = view.height
        if (w <= 0 || h <= 0) return null
        val size = kernel?.displaySize() ?: return null
        val videoWidth = size[0]
        val videoHeight = size[1]
        if (videoWidth <= 0 || videoHeight <= 0) return null
        val measured = RenderMeasure.measure(w, h, w, h, scaleType, videoWidth, videoHeight, 0)
        var measuredW = measured[0]
        var measuredH = measured[1]
        // 与视图只差 ≤1px 视为同一尺寸：RenderMeasure 的整数截断会让「小窗盒子 ↔ 视图」
        // 互相取整、逐帧来回抖（1220x686 ↔ 1220x687，surface 反复重挂）。
        if (Math.abs(measuredW - w) <= 1 && Math.abs(measuredH - h) <= 1) {
            measuredW = w
            measuredH = h
        }
        val left = (w - measuredW) / 2
        val top = (h - measuredH) / 2
        return Rect(left, top, left + measuredW, top + measuredH)
    }

    override fun doScreenShot(): Bitmap? =
        runCatching { MPVLib.grabThumbnail(0) }.getOrNull()

    override fun release() {
        kernel?.detachView()
        kernel = null
        (mpvView.parent as? android.view.ViewGroup)?.removeView(mpvView)
        mpvView.stop()
    }
}

class MpvRenderViewFactory private constructor() : PlayerRenderViewFactory() {

    override fun createRenderView(context: Context): PlayerRenderView = MpvRenderView(context)

    companion object {
        fun create(): MpvRenderViewFactory = MpvRenderViewFactory()
    }
}
