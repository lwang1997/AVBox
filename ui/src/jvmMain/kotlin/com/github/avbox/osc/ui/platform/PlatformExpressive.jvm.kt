package com.github.avbox.osc.ui.platform

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

// 桌面端没有 MaterialShapes：用圆角方形近似同样的"图标底座"观感
@Composable
actual fun platformCookieShape(): Shape = RoundedCornerShape(12.dp)

@Composable
actual fun platformAppBadgeShape(): Shape = RoundedCornerShape(18.dp)

@Composable
actual fun PlatformLoadingIndicator(modifier: Modifier, progress: (() -> Float)?) {
    if (progress == null) {
        CircularProgressIndicator(
            modifier = modifier,
            color = MaterialTheme.colorScheme.primary,
            strokeWidth = 4.dp,
        )
    } else {
        CircularProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = MaterialTheme.colorScheme.primary,
            strokeWidth = 4.dp,
        )
    }
}

@Composable
actual fun PlatformLinearProgress(modifier: Modifier) {
    LinearProgressIndicator(modifier = modifier)
}

@Composable
actual fun PlatformMorphButton(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    contentPadding: PaddingValues,
    interactionSource: MutableInteractionSource?,
    content: @Composable RowScope.() -> Unit,
) {
    // 桌面端没有 shapes 参数：固定胶囊外形，按下反馈靠调用方的 pressScale
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = RoundedCornerShape(percent = 50),
        contentPadding = contentPadding,
        interactionSource = interactionSource,
        content = content,
    )
}
