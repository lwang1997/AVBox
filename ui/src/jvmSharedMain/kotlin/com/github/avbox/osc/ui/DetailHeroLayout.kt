package com.github.avbox.osc.ui

const val FlatHeroMinSmallestWidthDp = 600

/**
 * 平板/横屏的「全屏海报 + 文字压底」版式判定。
 *
 * 这个版式假设海报铺满整屏、文案贴着屏幕底部堆叠——那是手机横屏/平板的设计。
 * 桌面窗口又宽又矮（如 2560x1400 逻辑 1230x809），套上去标题和播放按钮会贴在窗口最下沿，
 * 剧集/线路还得滚过一整屏才看得到，所以要由平台接缝 [platformSupportsFlatDetailHero] 否决。
 */
fun flatHeroLayout(smallestWidthDp: Int, widthDp: Int, heightDp: Int): Boolean =
    smallestWidthDp >= FlatHeroMinSmallestWidthDp && widthDp > heightDp

/**
 * 该平台是否启用 flat 详情版式。
 *
 * Android：保持原行为（平板横屏用全屏海报版式）。
 * 桌面：恒 false，走常规竖排 Hero（海报块 + 标题/信息/按钮 + 剧集/线路）。
 */
expect fun platformSupportsFlatDetailHero(): Boolean
