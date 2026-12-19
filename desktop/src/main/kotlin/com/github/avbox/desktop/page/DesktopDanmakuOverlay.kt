package com.github.avbox.desktop.page

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.github.avbox.desktop.danmaku.DanmuItem
import com.github.avbox.osc.ui.player.playerTextSize
import com.github.avbox.osc.util.DanmuSettingsConfig
import com.github.avbox.osc.util.DanmuSettingsState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * 桌面弹幕层：按播放位置驱动，滚动弹幕从右往左、顶部/底部弹幕居中停留。
 *
 * 位置由 mpv tick（约 200ms）提供，帧间用 [withFrameNanos] 插值，避免弹幕一跳一跳。
 * 设置项直接读共享的 [DanmuSettingsState]（开关 / 行数 / 速度 / 透明度 / 字号）。
 */
@Composable
fun DesktopDanmakuOverlay(
    items: List<DanmuItem>,
    positionMs: () -> Long,
    playing: Boolean,
    modifier: Modifier = Modifier,
) {
    val config = DanmuSettingsState.config
    if (items.isEmpty()) return

    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val baseSize = playerTextSize(24f)
    val positionProvider by rememberUpdatedState(positionMs)

    var nowMs by remember { mutableLongStateOf(positionProvider()) }

    // 只跟播放状态绑定：弹幕列表变化（换集）时不要让插值循环重启，
    // 否则每条弹幕都会按新的基准时间重新对齐，看起来就是整层弹幕来回抖。
    LaunchedEffect(playing) {
        if (!playing) {
            nowMs = positionProvider()
            return@LaunchedEffect
        }
        var basePosition = positionProvider()
        var baseNanos = 0L
        while (true) {
            withFrameNanos { frame ->
                if (baseNanos == 0L) {
                    baseNanos = frame
                    basePosition = positionProvider()
                }
                val actual = positionProvider()
                val interpolated = basePosition + (frame - baseNanos) / 1_000_000L
                // 拖动进度/刚起播时位置会跳变，超过 0.5s 就重新对齐
                if (abs(actual - interpolated) > 500L) {
                    basePosition = actual
                    baseNanos = frame
                }
                nowMs = basePosition + (frame - baseNanos) / 1_000_000L
            }
        }
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val widthPx = constraints.maxWidth.toFloat()
        val heightPx = constraints.maxHeight.toFloat()
        if (widthPx <= 0f || heightPx <= 0f) return@BoxWithConstraints

        val baseFontPx = with(density) { baseSize.toPx() }
        val lineHeight = baseFontPx * 1.45f
        val laneCount = config.maxLine
            .coerceAtMost((heightPx * 0.6f / lineHeight).toInt().coerceAtLeast(1))
        val baseFlightMs = (9000f / config.speed.coerceAtLeast(0.5f))
            .toLong()
            .coerceIn(4000L, 16000L)

        // 文本测量只跟「弹幕内容 + 字号」有关，与窗口尺寸无关，而且很贵（上万条逐条排版）。
        // 所以：测量放到后台线程做一次；窗口 resize（进/退全屏）只重算轨道，不再重新排版。
        val measured by produceState<List<MeasuredDanmaku>?>(
            initialValue = null,
            items,
            baseFontPx,
            density,
            config.sizeScale,
            config.timeOffsetSeconds,
            config.randomColor,
        ) {
            value = null
            value = withContext(Dispatchers.Default) {
                measureDanmaku(
                    items = items,
                    baseFontPx = baseFontPx,
                    sizeScale = config.sizeScale,
                    timeOffsetMs = config.timeOffsetSeconds * 1000L,
                    randomColor = config.randomColor,
                    measurer = measurer,
                    density = density,
                )
            }
        }

        val prepared = remember(measured, widthPx, laneCount, baseFlightMs, baseFontPx) {
            val list = measured ?: return@remember emptyList()
            placeDanmaku(
                measured = list,
                widthPx = widthPx,
                laneCount = laneCount,
                baseFlightMs = baseFlightMs,
                baseFontPx = baseFontPx,
            )
        }

        val alpha = config.alpha
        val height = heightPx
        Canvas(Modifier.fillMaxSize()) {
            val now = nowMs
            for (item in prepared) {
                if (now < item.startMs || now > item.endMs) continue
                val elapsed = (now - item.startMs).toFloat()
                val total = (item.endMs - item.startMs).toFloat().coerceAtLeast(1f)
                val progress = (elapsed / total).coerceIn(0f, 1f)
                val x = when (item.mode) {
                    MODE_BOTTOM, MODE_TOP -> (size.width - item.width) / 2f
                    else -> size.width - progress * (size.width + item.width)
                }
                val y = when (item.mode) {
                    MODE_BOTTOM -> height - (item.lane + 1) * lineHeight
                    else -> item.lane * lineHeight
                }
                drawText(
                    textLayoutResult = item.layout,
                    topLeft = Offset(x, y),
                    color = item.color,
                    alpha = alpha,
                )
            }
        }
    }
}

private const val MODE_BOTTOM = 4
private const val MODE_TOP = 5

private class PreparedDanmaku(
    val layout: TextLayoutResult,
    val color: Color,
    val mode: Int,
    val lane: Int,
    val startMs: Long,
    val endMs: Long,
) {
    val width: Float get() = layout.size.width.toFloat()
}

/** 已排好版的单条弹幕（与窗口尺寸无关，可在 resize 时复用）。 */
private class MeasuredDanmaku(
    val layout: TextLayoutResult,
    val color: Color,
    val mode: Int,
    val timeMs: Long,
    val width: Float,
)

/** 逐条文本测量：只在弹幕内容/字号变化时跑，调用方负责放到后台线程。 */
private fun measureDanmaku(
    items: List<DanmuItem>,
    baseFontPx: Float,
    sizeScale: Float,
    timeOffsetMs: Long,
    randomColor: Boolean,
    measurer: TextMeasurer,
    density: androidx.compose.ui.unit.Density,
): List<MeasuredDanmaku> {
    val out = ArrayList<MeasuredDanmaku>(items.size)
    for (item in items) {
        val time = item.timeMs + timeOffsetMs
        if (time < 0) continue
        val colorInt = if (randomColor) DanmuSettingsState.randomColorFor(item.text.hashCode()) else item.color
        val fontPx = (baseFontPx * sizeScale * (item.size / 25f)).coerceIn(12f, baseFontPx * 2.4f)
        val style = TextStyle(
            fontSize = with(density) { fontPx.toSp() },
            fontWeight = FontWeight.Medium,
            color = Color(colorInt),
            shadow = Shadow(
                color = Color.Black.copy(alpha = 0.9f),
                offset = Offset(1.5f, 1.5f),
                blurRadius = 2f,
            ),
        )
        val layout = measurer.measure(
            text = item.text,
            style = style,
            maxLines = 1,
            softWrap = false,
        )
        out.add(
            MeasuredDanmaku(
                layout = layout,
                color = Color(colorInt),
                mode = item.mode,
                timeMs = time,
                width = layout.size.width.toFloat(),
            ),
        )
    }
    return out
}

/** 只算轨道与起止时间（纯算术），resize 时重跑也只是几毫秒。 */
private fun placeDanmaku(
    measured: List<MeasuredDanmaku>,
    widthPx: Float,
    laneCount: Int,
    baseFlightMs: Long,
    baseFontPx: Float,
): List<PreparedDanmaku> {
    val scrollFree = LongArray(laneCount)
    val topFree = LongArray(laneCount)
    val bottomFree = LongArray(laneCount)
    val out = ArrayList<PreparedDanmaku>(measured.size)

    for (item in measured) {
        val time = item.timeMs
        when (item.mode) {
            MODE_TOP, MODE_BOTTOM -> {
                val free = if (item.mode == MODE_TOP) topFree else bottomFree
                val lane = (0 until laneCount).firstOrNull { free[it] <= time } ?: continue
                free[lane] = time + FIXED_DURATION_MS
                out.add(
                    PreparedDanmaku(
                        layout = item.layout,
                        color = item.color,
                        mode = item.mode,
                        lane = lane,
                        startMs = time,
                        endMs = time + FIXED_DURATION_MS,
                    ),
                )
            }

            else -> {
                val flight = (baseFlightMs * (widthPx + item.width) / (widthPx + baseFontPx * 8f))
                    .toLong()
                    .coerceIn(3000L, 20000L)
                val lane = (0 until laneCount).firstOrNull { scrollFree[it] <= time } ?: continue
                // 前一条完全进入屏幕后才允许下一条进同一条轨道
                val enterMs = (flight.toFloat() * widthPx / (widthPx + item.width))
                    .toLong()
                    .coerceAtLeast(600L)
                scrollFree[lane] = time + enterMs + 80L
                out.add(
                    PreparedDanmaku(
                        layout = item.layout,
                        color = item.color,
                        mode = item.mode,
                        lane = lane,
                        startMs = time,
                        endMs = time + flight,
                    ),
                )
            }
        }
    }
    return out
}

private const val FIXED_DURATION_MS = 4500L
