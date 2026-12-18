package com.github.avbox.osc.ui

import com.github.avbox.osc.ui.platform.htmlToPlainText

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.ui.components.LocalTopBarGlassBackdrop
import com.github.avbox.osc.ui.platform.isPlatformGlassSupported
import com.github.avbox.osc.ui.platform.platformDrawBackdrop
import com.github.avbox.osc.ui.theme.LiquidGlassState

@Composable
fun SectionTitleIcon(painter: Painter) {
    Icon(
        painter = painter,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.size(22.dp),
    )
}

@Composable
fun SectionTitleIcon(imageVector: ImageVector) {
    Icon(
        imageVector = imageVector,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.size(22.dp),
    )
}

const val DetailCardAlpha = 0.5f

@Composable
fun detailCardColor(): Color =
    MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = DetailCardAlpha)

@Composable
fun detailChipColors() = FilterChipDefaults.filterChipColors(
    containerColor = detailCardColor(),
    selectedContainerColor = detailCardColor(),
    labelColor = MaterialTheme.colorScheme.onSurface,
    selectedLabelColor = MaterialTheme.colorScheme.onSurface,
)

@Composable
fun detailChipBorder(selected: Boolean) = if (selected) {
    BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
} else {
    BorderStroke(0.dp, Color.Transparent)
}

val DetailItemHeight = 70.dp
val DetailItemMinWidth = 160.dp
val DetailItemWidth = 160.dp

private const val DetailGlassGlossAlpha = 0.06f
private const val DetailGlassHighlightTopAlpha = 0.35f
private const val DetailGlassHighlightBottomAlpha = 0.06f

/** 雾面那层很薄的白：只把"透明灰片"抬成"毛玻璃"，不改尺寸、圆角、文字颜色。 */
private const val DetailGlassFrostAlpha = 0.05f

/** 图片卡顶部的光泽：比普通卡片的 6% 略重，否则压在彩图上看不出来。 */
private const val DetailGlassSheenTopAlpha = 0.12f

/**
 * 图片卡的玻璃**底色**：模糊背幕 + 卡片底色 + 很薄的白雾，画在内容**下面**。
 *
 * 图片铺满时会被完全盖住；图片缺失/未加载时它就是那层毛玻璃 —— 没有它，
 * 图片卡的空态会露出一张半透明灰片，和同页普通卡片的玻璃质感对不上。
 */
@Composable
fun Modifier.detailGlassBackdrop(shape: Shape): Modifier {
    val backdrop = LocalTopBarGlassBackdrop.current
    val glassAvailable = backdrop != null &&
        LiquidGlassState.config.controlsEnabled &&
        isPlatformGlassSupported()
    val surfaceColor = detailCardColor()
    return if (glassAvailable) {
        val blurPx = with(LocalDensity.current) { LiquidGlassState.config.blurDp.dp.toPx() }
        this
            .platformDrawBackdrop(
                backdrop = backdrop,
                shape = { shape },
                effects = { blur(blurPx) },
                highlight = null,
                shadow = null,
                onDrawSurface = {
                    drawRect(surfaceColor)
                    drawRect(Color.White.copy(alpha = DetailGlassFrostAlpha))
                },
            )
            .clip(shape)
    } else {
        this.clip(shape).background(surfaceColor)
    }
}

/**
 * 详情页的玻璃雾面：形状、底色、圆角、光泽、描边全部保持原样，
 * 只是底色下面多采样一层模糊过的页面背幕，再压一层很薄的白雾。
 *
 * 不做折射、不投影、不带按压高光 —— 详情页一屏会有二十来张卡片同时铺开，
 * 那些"液态"效果在小尺寸上既糊字又耗性能。
 */
@Composable
fun Modifier.detailGlass(shape: Shape): Modifier {
    return detailGlassBackdrop(shape)
        .background(
            Brush.verticalGradient(
                0f to Color.White.copy(alpha = DetailGlassGlossAlpha),
                0.45f to Color.Transparent,
            ),
        )
        .border(
            width = 1.dp,
            brush = Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = DetailGlassHighlightTopAlpha),
                    Color.White.copy(alpha = DetailGlassHighlightBottomAlpha),
                ),
            ),
            shape = shape,
        )
}

/**
 * 图片卡的玻璃层：压在内容**之上**，和普通卡片同一套材质。
 *
 * 普通卡片的光泽/描边由 `background`/`border` 画在内容下面，会被整张海报盖住；
 * 这里改画在图片上面 —— 同样的白雾、同样的顶部光泽、同样 1dp 的亮边。
 * 调用方需要先 `clip(shape)`，白雾与光泽才会收在圆角内。
 */
@Composable
fun Modifier.detailGlassSheen(shape: Shape): Modifier = this.drawWithContent {
    drawContent()
    // 与普通卡片同一层雾：把照片压成玻璃，而不是一张裸图
    drawRect(Color.White.copy(alpha = DetailGlassFrostAlpha))
    drawRect(
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = DetailGlassSheenTopAlpha),
            0.55f to Color.Transparent,
        ),
    )
    val outline = shape.createOutline(size, layoutDirection, this)
    drawOutline(
        brush = Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = DetailGlassHighlightTopAlpha),
                Color.White.copy(alpha = DetailGlassHighlightBottomAlpha),
            ),
        ),
        outline = outline,
        // 外层 clip 会裁掉描边外侧那一半：用 2dp 描边，可见部分正好 1dp，
        // 和普通卡片的 `border(1.dp)` 一样粗（之前 1dp 描边被裁成 0.5dp，看着太细）。
        style = Stroke(width = 2.dp.toPx()),
    )
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
fun DetailItemCard(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = modifier
            .height(DetailItemHeight)
            .defaultMinSize(minWidth = DetailItemMinWidth)
            .detailGlass(shape)
            .then(
                if (selected) {
                    Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, shape)
                } else {
                    Modifier
                },
            )
            .then(
                if (onLongClick != null) {
                    Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)
                } else {
                    Modifier.clickable(onClick = onClick)
                },
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}

private val CR_LINK_REGEX = Regex("\\[a=cr:(?:\\{.*?\\}|\\[.*?\\])/](.*?)\\[/a]")
private val WHITESPACE_REGEX = Regex("\\s")

fun removeHtmlTag(info: String?): String {
    if (info.isNullOrEmpty()) return ""
    var text = info.replace(CR_LINK_REGEX, "$1")
    text = htmlToPlainText(text)
    return text.replace(WHITESPACE_REGEX, "")
}
