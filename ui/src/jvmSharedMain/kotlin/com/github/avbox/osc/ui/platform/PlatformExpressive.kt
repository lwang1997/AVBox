package com.github.avbox.osc.ui.platform

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape

/**
 * Material 3 Expressive 组件的接缝。
 *
 * Expressive 只在 androidx 的 material3 1.4+ 里提供，CMP 的 `material3-desktop`
 * 还没有对应实现（上游 Windows 版也是靠 PlatformExpressive 这层兜住的）。
 *
 * 共享代码统一调这里；Android 用 Expressive 原版，桌面退回到功能等价的 Material3 组件。
 */

/** 设置项图标底座的"饼干"形（Expressive 的 MaterialShapes.Cookie7Sided） */
@Composable
expect fun platformCookieShape(): Shape

/** App 图标底座（Android 是 12 边饼干形，桌面用大圆角矩形近似） */
@Composable
expect fun platformAppBadgeShape(): Shape

/** 加载指示器（Android 是 Expressive 的"胶囊包裹"圆环） */
@Composable
expect fun PlatformLoadingIndicator(
    modifier: Modifier = Modifier,
    progress: (() -> Float)? = null,
)

/** 线性进度条（Android 是波浪形，桌面是普通平条） */
@Composable
expect fun PlatformLinearProgress(modifier: Modifier = Modifier)

/**
 * 按压会变形的按钮（Expressive 的圆角胶囊 → 按下时收成方角）。
 *
 * 桌面端的 Material3 没有 `Button(shapes = ...)`，退回普通填充按钮，
 * 缩放反馈仍由调用方的 `Modifier.pressScale` 提供。
 */
@Composable
expect fun PlatformMorphButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
)
