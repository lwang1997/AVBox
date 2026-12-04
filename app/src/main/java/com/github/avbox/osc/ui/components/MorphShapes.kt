package com.github.avbox.osc.ui.components

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonShapes
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.ui.unit.dp

/** 胶囊 ↔ 方角：按下时圆角从 50% 收到 8dp（Expressive 的"形变"语言）。 */
internal val MorphPressCornerRadius = 8.dp

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal val PressMorphButtonShapes = ButtonShapes(
    shape = RoundedCornerShape(percent = 50),
    pressedShape = RoundedCornerShape(MorphPressCornerRadius),
)
