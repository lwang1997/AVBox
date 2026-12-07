package com.github.avbox.osc.player.mpv

import android.content.Context
import android.graphics.Bitmap
import android.view.View
import `is`.xyz.mpv.MPVLib
import com.github.avbox.osc.player.BasePlayerView
import com.github.avbox.osc.player.core.KernelPlayer
import com.github.avbox.osc.player.host.PlayerRenderView
import com.github.avbox.osc.player.host.PlayerRenderViewFactory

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

    private var scaleType: Int = BasePlayerView.SCREEN_SCALE_DEFAULT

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
