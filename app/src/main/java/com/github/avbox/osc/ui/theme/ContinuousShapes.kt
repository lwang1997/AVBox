package com.github.avbox.osc.ui.theme

import androidx.compose.ui.unit.dp
import com.github.avbox.osc.ui.platform.capsuleShape
import com.github.avbox.osc.ui.platform.continuousRoundedShape

internal val ContinuousCapsule = capsuleShape()

internal val ContinuousSheetTop = continuousRoundedShape(
    topStart = 36.dp,
    topEnd = 36.dp,
    bottomEnd = 0.dp,
    bottomStart = 0.dp,
)

internal val ContinuousSheetStart = continuousRoundedShape(
    topStart = 36.dp,
    topEnd = 0.dp,
    bottomEnd = 0.dp,
    bottomStart = 36.dp,
)

internal val ContinuousDialog = continuousRoundedShape(32.dp)

internal val ContinuousMenuContainer = continuousRoundedShape(22.dp)

internal val ContinuousMenuItem = continuousRoundedShape(18.dp)

internal val ContinuousPlayerPanel = continuousRoundedShape(32.dp)
