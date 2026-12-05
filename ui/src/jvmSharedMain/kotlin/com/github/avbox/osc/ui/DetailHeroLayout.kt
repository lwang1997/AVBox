package com.github.avbox.osc.ui

const val FlatHeroMinSmallestWidthDp = 600

/**
 * 平板/横屏的「全屏海报 + 文字压底」版式判定。
 *
 * 这个版式假设海报铺满整屏、文案贴着屏幕底部堆叠；原版桌面对宽窗口同样使用它，
 * 由页面自己铺全屏背幕与遮罩（详见 `DesktopDetailPage`），平台接缝只负责显式声明是否启用。
 */
fun flatHeroLayout(smallestWidthDp: Int, widthDp: Int, heightDp: Int): Boolean =
    smallestWidthDp >= FlatHeroMinSmallestWidthDp && widthDp > heightDp

/**
 * 该平台是否启用 flat 详情版式。
 *
 * Android / 桌面：宽窗口均启用全屏海报版式（与原版一致）。
 */
expect fun platformSupportsFlatDetailHero(): Boolean
