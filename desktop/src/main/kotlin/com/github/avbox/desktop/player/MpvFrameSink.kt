package com.github.avbox.desktop.player

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import com.sun.jna.Pointer
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.swing.SwingUtilities

/**
 * 视频帧缓冲（对齐上游 DesktopFrameSink）：
 * 渲染线程 `readPixels` 到字节 buffer 后 `publish`，UI 线程 `pull()` 拿到
 * 已经写进 Skia 位图的 [ImageBitmap]。buffer 循环复用（上限 4 块）。
 *
 * publish / invalidate 会经 `SwingUtilities.invokeLater` 触发 [onFrameReady]，
 * UI 层用它驱动 recompose（计数器 +1 即可）。
 */
class MpvFrameSink {

    /** 当前渲染面：target + 一块可复用的 Skia 位图。 */
    private class RenderSurface(val target: MpvRenderTarget) {
        val frameInfo: ImageInfo =
            ImageInfo(target.width, target.height, ColorType.RGB_888X, ColorAlphaType.OPAQUE)
        private val bitmap: Bitmap = Bitmap().apply { allocPixels(frameInfo) }
        private val pixelAddress: Long = bitmap.peekPixels()?.addr ?: 0L
        val image: ImageBitmap = bitmap.asComposeImageBitmap()

        fun write(pixels: ByteArray) {
            if (pixelAddress == 0L) return
            Pointer(pixelAddress).write(0L, pixels, 0, minOf(pixels.size, target.byteCount()))
            bitmap.notifyPixelsChanged()
        }
    }

    private var surface: RenderSurface? = null

    /**
     * 渲染面工厂：默认软件缓冲；GPU 模式下由 [MpvRenderHost] 换成 [MpvGlTarget]
     * （工厂只在渲染线程调用，GPU 实现依赖该线程 current 的 GL 上下文）。
     */
    @Volatile
    var targetFactory: (Int, Int) -> MpvRenderTarget = { width, height -> MpvSwTarget(width, height) }

    @Volatile
    private var stale: Boolean = false

    /** 待切换的尺寸（宽, 高）。 */
    private val requested = AtomicReference<IntArray?>()
    private val pending = AtomicReference<ByteArray?>(null)
    private val idle = ConcurrentLinkedQueue<ByteArray>()
    private val allocated = AtomicInteger()
    private val scheduled = AtomicBoolean(false)

    /** 帧就绪回调（invokeLater 语义，UI 线程执行）。 */
    var onFrameReady: () -> Unit = {}

    /** 已 publish 的帧数（自检/诊断用）。 */
    @Volatile
    var publishedFrames: Int = 0
        private set

    /** UI 请求指定尺寸的渲染面（video 尺寸来自 mpv snapshot，display 尺寸来自 Compose onSizeChanged）。 */
    fun requestSurface(displayWidth: Int, displayHeight: Int, videoWidth: Int, videoHeight: Int) {
        if (displayWidth <= 0 || displayHeight <= 0) return
        val size = MpvSwTarget.fitSize(displayWidth, displayHeight, videoWidth, videoHeight)
        surface?.let { current ->
            if (current.target.width == size.first && current.target.height == size.second) return
        }
        requested.get()?.let { queued ->
            if (queued[0] == size.first && queued[1] == size.second) return
        }
        requested.set(intArrayOf(size.first, size.second))
    }

    /** 渲染线程取当前 target（顺便切换新请求的面，并释放旧 target 的 GL 资源）。 */
    fun currentTarget(): MpvRenderTarget? {
        requested.getAndSet(null)?.let { size ->
            surface?.target?.close()
            surface = RenderSurface(targetFactory(size[0], size[1]))
            idle.clear()
            allocated.set(0)
        }
        return surface?.target
    }

    /** 渲染线程取一块空闲 buffer（或新分配，上限 4 块）。 */
    fun acquireBuffer(): ByteArray? {
        val target = surface?.target ?: return null
        val need = target.byteCount()
        while (true) {
            val pooled = idle.poll() ?: break
            if (pooled.size == need) return pooled
        }
        if (allocated.get() >= MAX_BUFFERS) return null
        allocated.incrementAndGet()
        return ByteArray(need)
    }

    /** 渲染线程发布一帧。 */
    fun publish(buffer: ByteArray) {
        stale = false
        publishedFrames++
        pending.getAndSet(buffer)?.let { dropped -> recycle(dropped) }
        notifyReady()
    }

    /** 内容过期（seek/换源），UI pull 时不再返回旧图。 */
    fun invalidate() {
        stale = true
        pending.getAndSet(null)?.let { dropped -> recycle(dropped) }
        notifyReady()
    }

    /** UI 线程：拿最新帧写进 Skia 位图并返回。无新帧时返回当前位图（保持画面）。 */
    fun pull(): ImageBitmap? {
        if (stale) return null
        val current = surface ?: return null
        val buffer = pending.getAndSet(null)
        if (buffer != null) {
            if (buffer.size == current.target.byteCount()) current.write(buffer)
            recycle(buffer)
        }
        return current.image
    }

    fun reset() {
        requested.set(null)
        pending.set(null)
        surface?.target?.close()
        surface = null
        stale = false
        idle.clear()
        allocated.set(0)
        publishedFrames = 0
    }

    private fun recycle(buffer: ByteArray) {
        val target = surface?.target ?: return
        if (buffer.size == target.byteCount()) idle.offer(buffer)
    }

    private fun notifyReady() {
        if (!scheduled.compareAndSet(false, true)) return
        SwingUtilities.invokeLater {
            scheduled.set(false)
            onFrameReady()
        }
    }

    companion object {
        private const val MAX_BUFFERS = 4
    }
}
