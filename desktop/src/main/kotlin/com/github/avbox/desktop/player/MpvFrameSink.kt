package com.github.avbox.desktop.player

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import com.github.avbox.osc.util.AppLog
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
 * 视频帧缓冲（对齐上游 DesktopFrameSink）。
 *
 * 渲染线程 `readPixels` 到字节 buffer 后 `publish`：**Skia 位图的写入在渲染线程完成**
 * （三块位图轮转，写入的永远不是 UI 正在画的那块），UI 线程 `pull()` 只拿一个已经写好的
 * [ImageBitmap] 引用，不再做整帧 memcpy —— 1080p 一帧 8MB，放在 UI 线程上是每帧几毫秒的
 * 硬开销，会直接拖慢全屏切换、控制条响应等所有交互。
 *
 * publish / invalidate 会经 `SwingUtilities.invokeLater` 触发 [onFrameReady]，
 * UI 层用它驱动重绘。
 */
class MpvFrameSink {

    /** 一块可以交给 Compose 绘制的位图：只能由渲染线程写，UI 线程只读。 */
    private class Frame(val target: MpvRenderTarget) {
        private val frameInfo: ImageInfo =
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

    private var target: MpvRenderTarget? = null

    /** 可复用的后置位图（渲染线程独占）。 */
    private val spares = ArrayDeque<Frame>()

    /** 当前交给 UI 绘制的那块位图（渲染线程换、UI 线程读）。 */
    private val front = AtomicReference<Frame?>(null)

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
    private val idle = ConcurrentLinkedQueue<ByteArray>()
    private val allocated = AtomicInteger()
    private val scheduled = AtomicBoolean(false)

    /** 渲染面重建时刻（用来量「全屏/退全屏后多久重新出画面」）。 */
    private var surfaceChangedAt = 0L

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
        target?.let { current ->
            if (current.width == size.first && current.height == size.second) return
        }
        requested.get()?.let { queued ->
            if (queued[0] == size.first && queued[1] == size.second) return
        }
        requested.set(intArrayOf(size.first, size.second))
    }

    /** 渲染线程取当前 target（顺便切换新请求的面，并释放旧 target 的 GL 资源）。 */
    @Synchronized
    fun currentTarget(): MpvRenderTarget? {
        requested.getAndSet(null)?.let { size -> recreate(size[0], size[1]) }
        return target
    }

    /** 渲染线程取一块空闲 buffer（或新分配，上限 4 块）。 */
    @Synchronized
    fun acquireBuffer(): ByteArray? {
        val need = target?.byteCount() ?: return null
        while (true) {
            val pooled = idle.poll() ?: break
            if (pooled.size == need) return pooled
        }
        if (allocated.get() >= MAX_BUFFERS) return null
        allocated.incrementAndGet()
        return ByteArray(need)
    }

    /** 渲染线程发布一帧：写进后置位图，再原子换到前台。 */
    @Synchronized
    fun publish(buffer: ByteArray) {
        stale = false
        publishedFrames++
        val frame = spares.removeFirstOrNull()
        if (frame == null) {
            recycle(buffer)
            return
        }
        frame.write(buffer)
        front.getAndSet(frame)?.let { retired -> spares.addLast(retired) }
        recycle(buffer)
        if (surfaceChangedAt > 0L) {
            AppLog.i("echo-mpv first frame after surface resize in " + (System.currentTimeMillis() - surfaceChangedAt) + "ms")
            surfaceChangedAt = 0L
        }
        notifyReady()
    }

    /** 内容过期（seek/换源），UI 不再返回旧图。 */
    fun invalidate() {
        stale = true
        notifyReady()
    }

    /** UI 线程：拿当前帧。写入已在渲染线程完成，这里只返回引用。 */
    fun pull(): ImageBitmap? {
        if (stale) return null
        return front.get()?.image
    }

    @Synchronized
    fun reset() {
        requested.set(null)
        releaseTarget()
        stale = false
        idle.clear()
        allocated.set(0)
        publishedFrames = 0
    }

    private fun recreate(width: Int, height: Int) {
        releaseTarget()
        val created = targetFactory(width, height)
        target = created
        repeat(FRAME_BUFFERS) { spares.addLast(Frame(created)) }
        idle.clear()
        allocated.set(0)
        AppLog.i("echo-mpv surface ${width}x$height")
        surfaceChangedAt = System.currentTimeMillis()
    }

    private fun releaseTarget() {
        target?.close()
        target = null
        spares.clear()
        // 旧位图可能还被上一帧的绘制引用，交给 GC；这里只保证不再有线程往里写
        front.set(null)
        surfaceChangedAt = 0L
    }

    private fun recycle(buffer: ByteArray) {
        val need = target?.byteCount() ?: return
        if (buffer.size == need) idle.offer(buffer)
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

        /** 位图轮转块数：UI 拿到的那块至少要有两帧的余量才不会被渲染线程回写。 */
        private const val FRAME_BUFFERS = 3
    }
}
