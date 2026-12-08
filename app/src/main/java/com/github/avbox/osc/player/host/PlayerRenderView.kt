package com.github.avbox.osc.player.host

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.view.View
import com.github.avbox.osc.player.core.KernelPlayer

interface PlayerRenderView {

    fun attachToPlayer(player: KernelPlayer)

    fun setVideoSize(videoWidth: Int, videoHeight: Int)

    fun setVideoRotation(degree: Int)

    fun setScaleType(scaleType: Int)

    fun getView(): View

    /**
     * 视频内容矩形（相对 [getView] 左上角）。null 表示视图矩形本身就是内容矩形
     * （EXO 系视图自测量成视频尺寸）。mpv 视图铺满容器、由 mpv 内部 letterbox，
     * 必须按视频尺寸换算后再上报——否则详情页小窗会拿容器矩形做反馈循环，
     * 盒子高度塌成约束高、宽度随动画随机停。
     */
    fun contentRect(): Rect? = null

    fun doScreenShot(): Bitmap?

    fun release()
}

abstract class PlayerRenderViewFactory {

    abstract fun createRenderView(context: Context): PlayerRenderView
}
