package com.github.avbox.osc.ui.page

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.avbox.osc.api.SearchSourcesState
import com.github.avbox.osc.ui.ConfigManageActivity
import com.github.avbox.osc.ui.PartitionListActivity
import com.github.avbox.osc.ui.SearchActivity
import com.github.avbox.osc.ui.page.HomeScreen
import com.github.avbox.osc.ui.page.HomeScreenActions
import com.github.avbox.osc.ui.page.HomeScreenState
import com.github.avbox.osc.ui.page.HomeSubscribeOption
import com.github.avbox.osc.ui.settings.UiSettingsState
import com.github.avbox.osc.util.HomeSettings

/**
 * 首页 app 薄壳：collect HomeViewModel 的 flow 组装成 :ui 的 [HomeScreen] 契约，
 * 平台职责（Activity 跳转 / Toast / 卡片点击分发）留在本文件。
 * 文件名与 :ui 侧不同（HomePage vs HomeScreen），避免同包同名 JVM 类冲突。
 */
@Composable
fun HomePage(
    vm: HomeViewModel,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    onOpenRecords: () -> Unit = {},
) {
    val context = LocalContext.current
    val currentSource by vm.currentSource.collectAsStateWithLifecycle()
    val continueWatching by vm.continueWatching.collectAsStateWithLifecycle()
    val continuePlayedPercents by vm.playedPercents.collectAsStateWithLifecycle()
    val continueEpisodeTotals by vm.episodeTotals.collectAsStateWithLifecycle()
    val sources by vm.sources.collectAsStateWithLifecycle()
    val rec by vm.rec.collectAsStateWithLifecycle()
    val heroTmdbPaths by vm.heroTmdbPaths.collectAsStateWithLifecycle()
    val partitions by vm.partitions.collectAsStateWithLifecycle()
    val sorts by vm.sorts.collectAsStateWithLifecycle()
    val activeSortId by vm.activeSortId.collectAsStateWithLifecycle()
    val pageLoading by vm.pageLoading.collectAsStateWithLifecycle()
    val sortLoadFailed by vm.sortLoadFailed.collectAsStateWithLifecycle()
    val homeLayout by HomeSettings.layoutFlow.collectAsStateWithLifecycle()
    val searchUi by SearchSourcesState.state.collectAsStateWithLifecycle()
    val subscribes by vm.subscribeItems.collectAsStateWithLifecycle()
    val activeSubscribeIndex by vm.activeSubscribeIndex.collectAsStateWithLifecycle()
    val sourceHealth by vm.sourceHealth.collectAsStateWithLifecycle()
    val siteManage by vm.siteManage.collectAsStateWithLifecycle()

    LaunchedEffect(homeLayout) { vm.onLayoutChanged() }
    LaunchedEffect(vm) {
        vm.pageErrorEvents.collect { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        }
    }
    LaunchedEffect(vm) {
        vm.actionMessages.collect { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            vm.refreshPartitions()
        }
    }

    // 订阅源自动被安全策略禁用时的提示（沿用 UiSettingsState 的本地化开关语义）
    HomeScreen(
        state = HomeScreenState(
            pageLoading = pageLoading,
            sources = sources,
            currentSource = currentSource,
            sourceHealth = sourceHealth,
            subscribeItems = subscribes.map { HomeSubscribeOption(it.name, it.url) },
            activeSubscribeIndex = activeSubscribeIndex,
            recState = rec.state,
            recVideos = rec.videos,
            heroTmdbPaths = heroTmdbPaths,
            partitions = partitions,
            sorts = sorts,
            activeSortId = activeSortId,
            continueWatching = continueWatching,
            playedPercents = continuePlayedPercents,
            episodeTotals = continueEpisodeTotals,
            sortLoadFailed = sortLoadFailed,
            tmdbCache = vm,
            searchSources = searchUi.sources,
            searchPickedKeys = searchUi.pickedKeys,
            siteManage = siteManage,
        ),
        actions = HomeScreenActions(
            onRefresh = vm::reload,
            onRetrySort = vm::retrySort,
            onSelectSort = vm::ensureLoaded,
            onApplyFilter = vm::applyFilter,
            onLoadMorePartition = vm::loadMorePartition,
            onRetryPartition = vm::retryPartition,
            onSwitchSource = vm::switchSource,
            onSwitchSubscribe = { option ->
                subscribes.firstOrNull { it.url == option.url }?.let(vm::switchSubscribe)
            },
            isSubscribeDisabled = { option ->
                subscribes.firstOrNull { it.url == option.url }
                    ?.let(vm::isSubscribeDisabled) ?: false
            },
            onRefreshSubscribes = vm::refreshSubscribes,
            onOpenSearch = {
                context.startActivity(Intent(context, SearchActivity::class.java))
            },
            onSearchSimilar = { context.jumpToSearch(it) },
            onApplySearchSources = { SearchSourcesState.applySelection(it) },
            onSiteManageReorder = vm::reorderSites,
            onSiteManageToggleHidden = vm::toggleSiteHidden,
            onSiteManageToggleProtected = vm::toggleSiteProtected,
            onUnlockSites = vm::unlockSites,
            onSetSitePassword = vm::setSitePassword,
            onLockSites = vm::lockSites,
            onOpenConfigManage = { ConfigManageActivity.start(context) },
            onOpenPartition = { PartitionListActivity.startForPartition(context, it) },
            onOpenDetail = { id, sourceKey, title, picture ->
                context.jumpToDetail(id, sourceKey, title, picture)
            },
            onOpenContinue = {
                context.jumpToDetail(it.id, it.sourceKey, it.name, it.pic)
            },
            onCardClick = { video ->
                context.dispatchVodCardClick(video, onAction = vm::handleAction)
            },
            isVideoCollected = vm::isVideoCollected,
            onCollectToggle = vm::toggleVideoCollect,
            onOpenRecords = onOpenRecords,
        ),
        contentPadding = contentPadding,
    )
}
