package com.github.avbox.osc.ui.platform

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonShapes
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

// 与原作者桌面版 1.4.0 同一实现：material3-desktop 1.13.0-beta02 已公开 Expressive API，
// 加载动画/波浪进度/饼干形图标底座与 Android 端逐项一致。

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
actual fun platformCookieShape(): Shape = MaterialShapes.Cookie7Sided.toShape()

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
actual fun platformAppBadgeShape(): Shape = MaterialShapes.Cookie12Sided.toShape()

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
actual fun PlatformLoadingIndicator(modifier: Modifier, progress: (() -> Float)?) {
    if (progress == null) {
        ContainedLoadingIndicator(modifier)
    } else {
        ContainedLoadingIndicator(progress = progress, modifier = modifier)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
actual fun PlatformLinearProgress(modifier: Modifier) {
    LinearWavyProgressIndicator(modifier)
}

/** 胶囊 ↔ 方角：按下时圆角从 50% 收到 8dp，这是 Expressive 的"形变"语言 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private val MorphButtonShapes = ButtonShapes(
    shape = RoundedCornerShape(percent = 50),
    pressedShape = RoundedCornerShape(8.dp),
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
actual fun PlatformMorphButton(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    contentPadding: PaddingValues,
    interactionSource: MutableInteractionSource?,
    content: @Composable RowScope.() -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shapes = MorphButtonShapes,
        contentPadding = contentPadding,
        interactionSource = interactionSource,
        content = content,
    )
}
