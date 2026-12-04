package com.github.avbox.osc.ui.platform

import androidx.compose.ui.text.PlatformTextStyle
import coil3.request.ImageRequest

// 桌面端不加淡入过渡：Skia 上的 crossfade 会多一层离屏合成，且上游同样没有
actual fun ImageRequest.Builder.platformCrossfade(enabled: Boolean): ImageRequest.Builder = this

// includeFontPadding 是 Android 的字体度量概念，桌面端交给 Skia 默认行高
// CMP 的 PlatformTextStyle 没有 includeFontPadding 参数（那是 Android 的字体度量），返回 null 用默认值
actual fun platformTextStyleNoFontPadding(): PlatformTextStyle? = null

// 桌面端 Coil3 的单例 ImageLoader 由 DesktopPlatform 安装，轮播预加载非必需，空实现即可。
actual fun platformPreloadImage(url: String) = Unit
