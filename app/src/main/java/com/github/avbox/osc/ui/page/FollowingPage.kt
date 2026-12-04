package com.github.avbox.osc.ui.page

import android.widget.Toast
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.github.avbox.osc.R
import com.github.avbox.osc.data.AppGraph
import com.github.avbox.osc.util.SubscribeList
import kotlinx.coroutines.launch

/**
 * Android 侧的追剧页壳：收集 `FollowingViewModel` 的状态，把导航/权限/通知这些平台动作
 * 包成 [FollowingActions] 交给共享视图。
 *
 * 视图本体在 `:ui` 的 `FollowingScreen(...)`，与桌面端共用。
 */
@Composable
fun FollowingPage(
    contentPadding: PaddingValues = PaddingValues(0.dp),
) {
    val vm: FollowingViewModel = viewModel()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val items by vm.items.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val selectedDay by vm.selectedDay.collectAsStateWithLifecycle()
    val editMode by vm.editMode.collectAsStateWithLifecycle()
    val selected by vm.selected.collectAsStateWithLifecycle()
    val episodeTotals by vm.episodeTotals.collectAsStateWithLifecycle()
    val siteTotals by vm.siteTotals.collectAsStateWithLifecycle()
    val playedPercents by vm.playedPercents.collectAsStateWithLifecycle()
    val today by vm.today.collectAsStateWithLifecycle()
    val rebindState by vm.rebind.collectAsStateWithLifecycle()
    val siteHealth by vm.siteHealth.collectAsStateWithLifecycle()

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refresh() }

    val actions = remember(vm, context) {
        FollowingActions(
            refresh = { vm.refresh() },
            enterEdit = { id -> if (id == null) vm.enterEdit() else vm.enterEdit(id) },
            exitEdit = { vm.exitEdit() },
            selectDay = { vm.selectDay(it) },
            refreshFromPull = { vm.refreshFromPull() },
            toggleSelected = { vm.toggleSelected(it) },
            pruneSelection = { vm.pruneSelection(it) },
            setWatched = { id, watched -> vm.setWatched(id, watched) },
            setReminder = { id, enabled -> vm.setReminder(id, enabled) },
            onReminderEnabled = {
                if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
                    Toast.makeText(
                        context,
                        R.string.follow_reminder_permission_hint,
                        Toast.LENGTH_LONG,
                    ).show()
                }
            },
            startRebind = { vm.startRebind(it) },
            deleteSelected = { vm.deleteSelected() },
            dismissRebind = { vm.dismissRebind() },
            rebindBackToSites = { vm.rebindBackToSites() },
            chooseRebindSite = { vm.chooseRebindSite(it) },
            searchRebind = { vm.searchRebind(it) },
            loadMoreRebind = { vm.loadMoreRebind() },
            confirmRebind = { vm.confirmRebind(it) },
            onOpenFollow = { follow ->
                val cid = follow.cid.orEmpty()
                when {
                    cid.isEmpty() || cid == AppGraph.followRepository.currentCid() ->
                        context.jumpToDetail(
                            follow.vodId, follow.sourceKey, follow.name, follow.pic,
                        )

                    SubscribeList.vodUrls().contains(cid) ->
                        scope.launch {
                            reopenViaSubscription(
                                context = context,
                                cid = cid,
                                sourceKey = follow.sourceKey,
                                vodId = follow.vodId,
                                name = follow.name,
                                pic = follow.pic,
                            )
                        }

                    else -> context.jumpToSearch(follow.name.orEmpty())
                }
            },
        )
    }

    FollowingScreen(
        contentPadding = contentPadding,
        items = items,
        loading = loading,
        refreshing = refreshing,
        selectedDay = selectedDay,
        editMode = editMode,
        selected = selected,
        episodeTotals = episodeTotals,
        siteTotals = siteTotals,
        playedPercents = playedPercents,
        today = today,
        rebindState = rebindState,
        siteHealth = siteHealth,
        posterCache = vm,
        actions = actions,
    )
}
