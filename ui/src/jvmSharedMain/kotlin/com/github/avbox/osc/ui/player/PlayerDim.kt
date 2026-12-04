package com.github.avbox.osc.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.ui.platform.screenHeightDp
import com.github.avbox.osc.ui.platform.screenWidthDp
import kotlin.math.roundToInt

/**
 * 播放器毫米设计稿尺寸系统：所有间距/字号按 1280 设计稿宽度等比缩放。
 * 旧实现从 Android `dimens.xml`（mm 单位）经 TypedValue 读取，
 * 下沉后调用点直接传毫米数值（`R.dimen.vs_30` → `playerDim(30f)`）。
 */
private const val PLAYER_DESIGN_WIDTH = 1280f

@Composable
fun playerMmScale(): Float {
    val container = LocalWindowInfo.current.containerSize
    val longEdgePx = if (container.width > 0 && container.height > 0) {
        maxOf(container.width, container.height).toFloat()
    } else {
        maxOf(screenWidthDp(), screenHeightDp()) * LocalDensity.current.density
    }
    return if (longEdgePx > 0f) longEdgePx / PLAYER_DESIGN_WIDTH else 1f
}

@Composable
fun playerDim(mm: Float): Dp {
    val px = mm * playerMmScale()
    val pxInt = if (px == 0f) 0 else px.roundToInt().coerceAtLeast(1)
    return with(LocalDensity.current) { pxInt.toFloat().toDp() }
}

@Composable
fun playerTextSize(mm: Float): TextUnit {
    val px = mm * playerMmScale()
    val safePx = if (px.isFinite()) px.coerceAtLeast(0f) else 0f
    return with(LocalDensity.current) { safePx.toSp() }
}

@Composable
fun playerEdgePadding(): Dp =
    if (screenWidthDp() >= 600) 48.dp else 16.dp
