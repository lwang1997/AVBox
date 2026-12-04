package com.github.avbox.osc.ui.page

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.R
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.components.CapsuleSegmentedButton
import com.github.avbox.osc.ui.components.SegmentOption
import com.github.avbox.osc.ui.components.TopBarActionBox
import com.github.avbox.ui.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** 源诊断：单源调试与批量体检共用一个入口，用顶部分段控件切换。 */
@Composable
fun SourceToolsScreen(onNavigateBack: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    AppTopBarScaffold(
        titleContent = {
            Text(
                text = stringResource(Res.string.source_tools_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        navigationIcon = {
            TopBarActionBox(
                Res.drawable.ic_arrow_left,
                stringResource(Res.string.common_back),
                onClick = onNavigateBack,
            )
        },
    ) { topPadding, bottomPadding ->
        Column(Modifier.fillMaxSize()) {
            CapsuleSegmentedButton(
                options = listOf(
                    SegmentOption(
                        label = stringResource(Res.string.source_tools_tab_health),
                        value = 0,
                        iconPainter = painterResource(Res.drawable.ic_settings_source_health),
                    ),
                    SegmentOption(
                        label = stringResource(Res.string.source_tools_tab_debug),
                        value = 1,
                        iconPainter = painterResource(Res.drawable.ic_settings_source_debug),
                    ),
                ),
                selectedValue = tab,
                onOptionSelected = { tab = it },
                containerColor = MaterialTheme.colorScheme.surfaceBright,
                stableShape = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = topPadding + 8.dp),
            )
            Box(Modifier.weight(1f)) {
                AnimatedContent(
                    targetState = tab,
                    transitionSpec = {
                        val toRight = targetState > initialState
                        (
                            slideInHorizontally(spring(stiffness = Spring.StiffnessMedium)) { full ->
                                if (toRight) full / 4 else -full / 4
                            } + fadeIn(spring(stiffness = Spring.StiffnessMedium))
                            ).togetherWith(
                            slideOutHorizontally(spring(stiffness = Spring.StiffnessMedium)) { full ->
                                if (toRight) -full / 4 else full / 4
                            } + fadeOut(spring(stiffness = Spring.StiffnessMedium)),
                        )
                    },
                    label = "sourceToolsSegment",
                ) { mode ->
                    if (mode == 0) {
                        SourceHealthPanel(bottomPadding)
                    } else {
                        SourceDebugPanel(bottomPadding)
                    }
                }
            }
        }
    }
}
