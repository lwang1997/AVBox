package com.github.avbox.osc.ui.platform

import androidx.compose.ui.text.PlatformTextStyle
import coil3.request.ImageRequest

/**
 * 图片请求的跨平台差异。
 *
 * - Android 的 Coil 支持 crossfade / `Transition.Factory.NONE`；桌面端 Coil3 的
 *   过渡实现依赖平台位图管线，这里直接不加过渡。
 * - `PlatformTextStyle.includeFontPadding` 只在 Android 生效，桌面返回 null。
 */
expect fun ImageRequest.Builder.platformCrossfade(enabled: Boolean): ImageRequest.Builder

expect fun platformTextStyleNoFontPadding(): PlatformTextStyle?
