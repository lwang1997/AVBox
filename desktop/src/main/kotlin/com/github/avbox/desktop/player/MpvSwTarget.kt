package com.github.avbox.desktop.player

import com.sun.jna.Memory
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * mpv software render target（对齐上游 MpvSwTarget）：
 * 一块 `rgb0` 格式的 JNA 内存，尺寸按显示区与视频宽高比 fit（上限 1920x1080，下限 16）。
 */
class MpvSwTarget(override val width: Int, override val height: Int) : MpvRenderTarget {

    private val size: Memory = Memory(8L).apply {
        setInt(0L, width)
        setInt(4L, height)
    }
    private val format: Memory = MpvLibrary.utf8(MpvLibrary.SW_FORMAT)
    private val stride: Memory = Memory(8L).apply { setLong(0L, strideBytes().toLong()) }
    val buffer: Memory = Memory(width.toLong() * MpvLibrary.BYTES_PER_PIXEL * height.toLong())
    override val params: Memory = MpvLibrary.paramBlock(
        listOf(
            MpvLibrary.RENDER_PARAM_SW_SIZE to size,
            MpvLibrary.RENDER_PARAM_SW_FORMAT to format,
            MpvLibrary.RENDER_PARAM_SW_STRIDE to stride,
            MpvLibrary.RENDER_PARAM_SW_POINTER to buffer,
        ),
    )

    fun strideBytes(): Int = width * MpvLibrary.BYTES_PER_PIXEL

    override fun byteCount(): Int = strideBytes() * height

    override fun readPixels(target: ByteArray) {
        val length = min(target.size, byteCount())
        buffer.read(0L, target, 0, length)
    }

    companion object {
        private const val MIN_SIDE = 16
        private const val DEFAULT_BOX_WIDTH = 640
        private const val DEFAULT_BOX_HEIGHT = 360

        /** 按视频宽高比适配显示区（不放大超过显示区，封顶 1920x1080）。 */
        fun fit(displayWidth: Int, displayHeight: Int, videoWidth: Int, videoHeight: Int): MpvSwTarget {
            val size = fitSize(displayWidth, displayHeight, videoWidth, videoHeight)
            return MpvSwTarget(size.first, size.second)
        }

        fun fitSize(displayWidth: Int, displayHeight: Int, videoWidth: Int, videoHeight: Int): Pair<Int, Int> {
            val boxWidth = if (displayWidth > 0) displayWidth else DEFAULT_BOX_WIDTH
            val boxHeight = if (displayHeight > 0) displayHeight else DEFAULT_BOX_HEIGHT
            if (videoWidth <= 0 || videoHeight <= 0) {
                return cappedSize(boxWidth, boxHeight)
            }
            val scale = min(boxWidth.toDouble() / videoWidth, boxHeight.toDouble() / videoHeight)
                .takeIf { it > 0.0 } ?: 1.0
            return cappedSize(
                (videoWidth * scale).roundToInt(),
                (videoHeight * scale).roundToInt(),
            )
        }

        private fun cappedSize(rawWidth: Int, rawHeight: Int): Pair<Int, Int> {
            var width = max(rawWidth, MIN_SIDE)
            var height = max(rawHeight, MIN_SIDE)
            if (width > MpvLibrary.MAX_RENDER_WIDTH) {
                height = height * MpvLibrary.MAX_RENDER_WIDTH / width
                width = MpvLibrary.MAX_RENDER_WIDTH
            }
            if (height > MpvLibrary.MAX_RENDER_HEIGHT) {
                width = width * MpvLibrary.MAX_RENDER_HEIGHT / height
                height = MpvLibrary.MAX_RENDER_HEIGHT
            }
            return max(width, MIN_SIDE) to max(height, MIN_SIDE)
        }
    }
}
