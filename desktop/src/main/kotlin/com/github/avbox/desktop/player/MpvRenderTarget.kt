package com.github.avbox.desktop.player

import com.sun.jna.Memory

/**
 * mpv 渲染目标抽象：软件缓冲（[MpvSwTarget]）与 GPU 离屏 FBO（[MpvGlTarget]）。
 *
 * 实例只在 mpv-render 线程创建/使用；[close] 也必须在持有对应 GL 上下文的线程调用。
 */
interface MpvRenderTarget {

    val width: Int

    val height: Int

    /** 传给 `mpv_render_context_render` 的参数数组（以 0/null 结尾）。 */
    val params: Memory

    fun byteCount(): Int

    /** 把渲染结果回读进 [target]（每像素 4 字节，RGB 通道在前）。 */
    fun readPixels(target: ByteArray)

    /** 释放 target 独占资源（GL 纹理/FBO）；软件缓冲无需释放。 */
    fun close() {}
}
