package com.github.avbox.desktop.player

import com.github.avbox.osc.util.AppLog
import com.sun.jna.Memory
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL12
import org.lwjgl.opengl.GL30
import org.lwjgl.system.MemoryUtil
import java.nio.ByteBuffer

/**
 * GPU 渲染目标：离屏 FBO + RGBA8 纹理。
 *
 * mpv 通过 `RENDER_PARAM_OPENGL_FBO` 直接画进 FBO（`FLIP_Y=1` 让画面顶朝下，
 * 与 Skia 位图方向一致），随后 `glReadPixels` 回读到复用 buffer 交给 Compose。
 *
 * 必须在 mpv-render 线程、且 GL 上下文 current 时构造/使用/释放。
 */
class MpvGlTarget(override val width: Int, override val height: Int) : MpvRenderTarget {

    private val texture: Int = GL11.glGenTextures()

    private val framebuffer: Int = GL30.glGenFramebuffers()

    private val fbo: Memory = Memory(16L).apply {
        setInt(0L, framebuffer)
        setInt(4L, width)
        setInt(8L, height)
        setInt(12L, GL11.GL_RGBA8)
    }

    private val flipY: Memory = Memory(4L).apply { setInt(0L, 1) }

    override val params: Memory = MpvLibrary.paramBlock(
        listOf(
            MpvLibrary.RENDER_PARAM_OPENGL_FBO to fbo,
            MpvLibrary.RENDER_PARAM_FLIP_Y to flipY,
        ),
    )

    private val readBuffer: ByteBuffer = MemoryUtil.memAlloc(width * height * 4)

    init {
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE)
        GL11.glTexImage2D(
            GL11.GL_TEXTURE_2D,
            0,
            GL11.GL_RGBA8,
            width,
            height,
            0,
            GL11.GL_RGBA,
            GL11.GL_UNSIGNED_BYTE,
            null as ByteBuffer?,
        )
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0)
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer)
        GL30.glFramebufferTexture2D(
            GL30.GL_FRAMEBUFFER,
            GL30.GL_COLOR_ATTACHMENT0,
            GL11.GL_TEXTURE_2D,
            texture,
            0,
        )
        val status = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER)
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0)
        if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
            AppLog.e(TAG, "FBO incomplete: status=0x" + Integer.toHexString(status) + " size=${width}x$height")
        }
    }

    override fun byteCount(): Int = width * height * 4

    override fun readPixels(target: ByteArray) {
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer)
        GL11.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0)
        GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1)
        readBuffer.clear()
        GL11.glReadPixels(0, 0, width, height, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, readBuffer)
        // glReadPixels 从 FBO 底部（y=0）开始读，Skia 位图第 0 行是顶部：
        // 这里逐行倒序写入，避免画面上下颠倒。
        val stride = width * 4
        val rows = height
        val limit = minOf(target.size, byteCount())
        readBuffer.position(0)
        for (row in 0 until rows) {
            val src = (rows - 1 - row) * stride
            if (src + stride > limit) break
            readBuffer.position(src)
            readBuffer.get(target, row * stride, stride)
        }
    }

    override fun close() {
        MemoryUtil.memFree(readBuffer)
        GL30.glDeleteFramebuffers(framebuffer)
        GL11.glDeleteTextures(texture)
    }

    private companion object {
        private const val TAG = "MpvGl"
    }
}
