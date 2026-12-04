package com.github.avbox.osc.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import com.github.avbox.osc.api.ApiConfig
import com.github.avbox.osc.ui.page.DetailContentScreen
import com.github.avbox.osc.ui.page.jumpToSearch

/** app 侧薄壳：collect ViewModel 状态 + Activity 分发，UI 全部在 `:ui` 的 DetailContentScreen。 */
@Composable
internal fun DetailContent(
    activity: DetailActivity,
    vm: DetailViewModel,
    listState: LazyListState,
    onPosterPic: (String) -> Unit,
    onSeed: (Int?) -> Unit,
) {
    val vodUi by vm.vodUi.collectAsState()
    val info = vodUi?.info ?: return

    val currentSource = ApiConfig.get().getSource(vm.firstsourceKey)
    val displaySourceName = currentSource?.name ?: vm.firstsourceKey

    DetailContentScreen(
        host = vm,
        info = info,
        displaySourceName = displaySourceName,
        listState = listState,
        onPosterPic = onPosterPic,
        onSeed = onSeed,
        onBack = { activity.onBackPressedDispatcher.onBackPressed() },
        onSearch = { activity.jumpToSearch(it) },
        onMusic = { activity.openMusicPlayer() },
        onCast = { activity.openCast() },
    )
}
