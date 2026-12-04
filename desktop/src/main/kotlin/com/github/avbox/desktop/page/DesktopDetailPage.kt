package com.github.avbox.desktop.page

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.avbox.desktop.data.DesktopSourceClient
import com.github.avbox.desktop.data.DesktopSourceClient.Outcome
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.ui.components.LoadState
import com.github.avbox.osc.ui.components.LoadStateBox
import com.github.avbox.osc.ui.page.DetailContentScreen
import com.github.avbox.osc.ui.platform.PlatformLoadingIndicator

/**
 * 桌面端详情页：与手机端共用 `:ui` 的 DetailContentScreen（Hero/剧集/线路/TMDB 区块同一份代码）。
 * 数据层走 DesktopSourceClient（type=1/4 纯 HTTP），状态容器是 [DesktopDetailHost]。
 */
@Composable
fun DesktopDetailPage(
    client: DesktopSourceClient,
    source: SourceBean,
    videoId: String,
    fallbackTitle: String,
    onBack: () -> Unit,
    onPlay: (url: String, label: String, episodes: List<Pair<String, String>>, index: Int, playFlag: String?) -> Unit = { _, _, _, _, _ -> },
) {
    val scope = rememberCoroutineScope()
    val host = remember(source.key, videoId) { DesktopDetailHost(source, videoId, scope) }
    var loading by remember(source.key, videoId) { mutableStateOf(true) }
    var error by remember(source.key, videoId) { mutableStateOf<String?>(null) }

    LaunchedEffect(source.key, videoId) {
        loading = true
        error = null
        when (val outcome = client.detail(source, videoId)) {
            is Outcome.Ok -> {
                if (!host.submitVideo(outcome.value)) {
                    error = "该条目没有可播放线路"
                }
            }
            is Outcome.Err -> error = outcome.message
        }
        loading = false
    }

    LaunchedEffect(host) {
        host.onPlayEpisode = { url, label, episodes, index ->
            onPlay(
                url,
                fallbackTitle + "·" + label,
                episodes.map { (it.name ?: "") to (it.url ?: "") },
                index,
                host.info?.playFlag,
            )
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        when {
            loading -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                PlatformLoadingIndicator(Modifier.size(64.dp))
            }

            error != null -> LoadStateBox(
                state = LoadState.Empty,
                emptyText = error ?: "",
                errorText = "",
                retryText = "",
                modifier = Modifier.fillMaxSize(),
            )

            else -> {
                val snapshot by host.vodUi.collectAsState()
                val info = snapshot?.info
                if (info != null) {
                    DetailContentScreen(
                        host = host,
                        info = info,
                        displaySourceName = source.name ?: source.key.orEmpty(),
                        listState = rememberLazyListState(),
                        onPosterPic = {},
                        onSeed = {},
                        onBack = onBack,
                        onSearch = { /* 桌面搜索入口在浏览页顶栏，详情页暂不跳转 */ },
                        onMusic = {},
                        onCast = {},
                    )
                }
            }
        }
    }
}
