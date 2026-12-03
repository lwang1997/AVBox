package com.github.avbox.osc.ui.theme

import androidx.compose.ui.unit.dp
import com.github.avbox.osc.ui.platform.capsuleShape
import com.github.avbox.osc.ui.platform.continuousRoundedShape

val ContinuousCapsule = capsuleShape()

val ContinuousSheetTop = continuousRoundedShape(
    topStart = 36.dp,
    topEnd = 36.dp,
    bottomEnd = 0.dp,
    bottomStart = 0.dp,
)

val ContinuousSheetStart = continuousRoundedShape(
    topStart = 36.dp,
    topEnd = 0.dp,
    bottomEnd = 0.dp,
    bottomStart = 36.dp,
)

val ContinuousDialog = continuousRoundedShape(32.dp)

val ContinuousMenuContainer = continuousRoundedShape(22.dp)

val ContinuousMenuItem = continuousRoundedShape(18.dp)

val ContinuousPlayerPanel = continuousRoundedShape(32.dp)
