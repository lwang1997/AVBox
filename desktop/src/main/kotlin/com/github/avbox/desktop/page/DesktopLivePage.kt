package com.github.avbox.desktop.page

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import com.github.avbox.desktop.data.DesktopConfigRepository
import com.github.avbox.desktop.data.DesktopLiveEpg
import com.github.avbox.desktop.data.DesktopSourceClient
import com.github.avbox.osc.bean.LiveChannelGroup
import com.github.avbox.osc.bean.LiveChannelItem
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.ui.components.AVBoxAlertDialog
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.components.TopBarActionBox
import com.github.avbox.osc.ui.platform.PlatformBackHandler
import com.github.avbox.osc.ui.platform.PlatformToast
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.common_back
import com.github.avbox.ui.resources.common_cancel
import com.github.avbox.ui.resources.common_confirm
import com.github.avbox.ui.resources.common_live
import com.github.avbox.ui.resources.common_refresh
import com.github.avbox.ui.resources.common_search
import com.github.avbox.ui.resources.ic_arrow_left
import com.github.avbox.ui.resources.ic_settings_sync
import com.github.avbox.ui.resources.ic_tab_collect
import com.github.avbox.ui.resources.ic_tab_collect_filled
import com.github.avbox.ui.resources.icon_lock
import com.github.avbox.ui.resources.player_ic_menu_episodes
import com.github.avbox.ui.resources.live_all_channels
import com.github.avbox.ui.resources.live_epg
import com.github.avbox.ui.resources.live_exit_fullscreen
import com.github.avbox.ui.resources.live_epg_empty
import com.github.avbox.ui.resources.live_epg_of
import com.github.avbox.ui.resources.live_favorite
import com.github.avbox.ui.resources.live_favorites
import com.github.avbox.ui.resources.live_line_index
import com.github.avbox.ui.resources.live_live_source
import com.github.avbox.ui.resources.live_loading_channels
import com.github.avbox.ui.resources.live_next_day
import com.github.avbox.ui.resources.live_now_playing
import com.github.avbox.ui.resources.live_password_hint
import com.github.avbox.ui.resources.live_password_title
import com.github.avbox.ui.resources.live_prev_day
import com.github.avbox.ui.resources.live_replay_line
import com.github.avbox.ui.resources.live_replaying
import com.github.avbox.ui.resources.live_search_hint
import com.github.avbox.ui.resources.live_today
import com.github.avbox.ui.resources.live_wrong_password
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 桌面端直播页（重做版）：左侧分组 / 直播源 + 中间内嵌播放器 + 右侧频道网格 + EPG 侧栏。
 *
 * 与旧版的区别：
 * - 所有状态收敛到 [DesktopLiveController]，页面只读 state + 派发动作；
 * - 播放器内嵌在页面上方并复用单个 mpv 内核，切台只 `loadfile`；
 * - EPG 常驻侧栏而非 AlertDialog，切频道/日期/线路即时更新；
 * - 换源后选中分组、线路、密码态全部重置，避免错位。
 */
@Composable
fun DesktopLivePage(
    repo: DesktopConfigRepository,
    client: DesktopSourceClient,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    onBack: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val controller = remember { DesktopLiveController(repo, scope) }
    val state by controller.state.collectAsState()

    val startPad = contentPadding.calculateStartPadding(LocalLayoutDirection.current)
    val endPad = contentPadding.calculateEndPadding(LocalLayoutDirection.current)
    val bottomPad = contentPadding.calculateBottomPadding()

    PlatformBackHandler(enabled = onBack != null) {
        onBack?.invoke()
    }

    // 离开页面时确保窗口全屏状态不残留
    DisposableEffect(Unit) {
        onDispose {
            controller.exitFullscreen()
            com.github.avbox.desktop.DesktopWindowHost.exitFullscreen?.invoke()
        }
    }

    fun toggleFullscreen() {
        val next = !state.fullscreen
        controller.toggleFullscreen()
        val applied = com.github.avbox.desktop.DesktopWindowHost.toggleFullscreen?.invoke() ?: false
        if (!applied && next) {
            // 没有窗口级全屏接缝时用页内全屏兜底（控制器状态已是 next）
            PlatformToast.show("已切换到页内全屏，按 Esc 退出")
        }
    }

    fun exitFullscreen() {
        controller.exitFullscreen()
        com.github.avbox.desktop.DesktopWindowHost.exitFullscreen?.invoke()
    }

    if (state.fullscreen) {
        Box(Modifier.fillMaxSize()) {
            DesktopLivePlayerHost(
                playing = state.playing,
                onToggleFullscreen = { exitFullscreen() },
                onExitFullscreen = { exitFullscreen() },
                onNextSource = { controller.nextSource() },
                fullscreen = true,
                modifier = Modifier.fillMaxSize(),
            )
            // 全屏也要能选台：左上角「频道列表」按钮 + 退出全屏
            FullscreenChannelControls(
                drawerOpen = state.channelDrawerOpen,
                onToggleDrawer = { controller.toggleChannelDrawer() },
                onExit = { exitFullscreen() },
                modifier = Modifier.align(Alignment.TopStart).padding(12.dp),
            )
            if (state.channelDrawerOpen) {
                FullscreenChannelDrawer(
                    state = state,
                    onSelectSource = { controller.selectSource(it) },
                    onSelectGroup = { controller.selectGroup(it) },
                    onToggleFavorites = { controller.toggleFavoritesOnly() },
                    onPickChannel = { controller.pickChannel(it) },
                    onToggleFavorite = { controller.toggleFavorite(it) },
                    onClose = { controller.closeChannelDrawer() },
                    modifier = Modifier.align(Alignment.TopStart).padding(top = 64.dp, start = 12.dp),
                )
            }
        }
        return
    }

    AppTopBarScaffold(
        topBarStartInset = startPad,
        titleContent = {
            Text(
                text = stringResource(Res.string.common_live),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        navigationIcon = if (onBack != null) {
            {
                TopBarActionBox(
                    iconRes = Res.drawable.ic_arrow_left,
                    contentDescription = stringResource(Res.string.common_back),
                    onClick = onBack,
                )
            }
        } else {
            null
        },
        actions = {
            TopBarActionBox(
                iconRes = Res.drawable.ic_settings_sync,
                contentDescription = stringResource(Res.string.common_refresh),
                onClick = { controller.reload(forceNetwork = true) },
            )
        },
    ) { topPad, _ ->
        Row(
            Modifier
                .fillMaxSize()
                .padding(top = topPad, start = startPad, end = endPad, bottom = bottomPad),
        ) {
            LiveSidebar(
                state = state,
                onSelectSource = { controller.selectSource(it) },
                onSelectGroup = { controller.selectGroup(it) },
                onToggleFavorites = { controller.toggleFavoritesOnly() },
                onReload = { controller.reload(forceNetwork = true) },
                modifier = Modifier.width(210.dp).fillMaxHeight(),
            )
            VerticalDividerSoft()
            Column(Modifier.weight(1f).fillMaxHeight()) {
                // 播放器：主栏顶部居中，16:9 画面 + 下方控制条（控制条不压字幕）
                Box(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    DesktopLivePlayerHost(
                        playing = state.playing,
                        onToggleFullscreen = { toggleFullscreen() },
                        onExitFullscreen = { exitFullscreen() },
                        onNextSource = { controller.nextSource() },
                        // 预览按主栏宽度的一半，给下方频道网格留足高度
                        modifier = Modifier
                            .fillMaxWidth(0.5f)
                            .clip(RoundedCornerShape(8.dp)),
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    LiveChannelGrid(
                        state = state,
                        onQueryChange = { controller.setQuery(it) },
                        onPickChannel = { controller.pickChannel(it) },
                        onOpenEpg = { controller.openEpg(it) },
                        onToggleFavorite = { controller.toggleFavorite(it) },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                    if (state.epg.visible) {
                        VerticalDividerSoft()
                        LiveEpgPanel(
                            epg = state.epg,
                            onClose = { controller.closeEpg() },
                            onDateChange = { controller.setEpgDate(it) },
                            onLineChange = { controller.setEpgLine(it) },
                            onPlayLive = { item ->
                                controller.play(item, state.epg.lineIndex)
                                controller.closeEpg()
                            },
                            onPlayReplay = { program ->
                                val item = state.epg.channel ?: return@LiveEpgPanel
                                val url = DesktopLiveEpg.catchupUrl(item, program, state.epg.lineIndex)
                                if (url != null) controller.playReplay(item, url, state.epg.lineIndex)
                                else PlatformToast.show("该线路不支持回看")
                            },
                            modifier = Modifier.width(320.dp).fillMaxHeight(),
                        )
                    }
                }
            }
        }
    }

    // 密码分组保持对话框（掩码输入），线路切换已改为播放器上的「线路 X/N」按钮
    state.pendingGroup?.let { group ->
        LivePasswordDialog(
            title = group.groupName.orEmpty(),
            input = state.passwordInput,
            error = state.passwordError,
            onInput = { controller.onPasswordInput(it) },
            onConfirm = { controller.confirmPassword() },
            onDismiss = { controller.dismissPassword() },
        )
    }
}

// ------------------------------------------------------------------
// 左侧：直播源 + 分组 + 收藏
// ------------------------------------------------------------------

@Composable
private fun LiveSidebar(
    state: DesktopLiveUiState,
    onSelectSource: (Int) -> Unit,
    onSelectGroup: (LiveChannelGroup) -> Unit,
    onToggleFavorites: () -> Unit,
    onReload: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val favoritesText = stringResource(Res.string.live_favorites)
    val sourceText = stringResource(Res.string.live_live_source)
    val allText = stringResource(Res.string.live_all_channels)
    LazyColumn(
        modifier = modifier.padding(vertical = 8.dp, horizontal = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (state.sources.size > 1) {
            item(key = "__sources__") {
                Column(Modifier.padding(bottom = 4.dp)) {
                    SectionLabel(sourceText)
                    state.sources.forEachIndexed { index, source ->
                        SidebarRow(
                            text = source.name.ifBlank { "直播源 " + (index + 1) },
                            selected = index == state.sourceIndex,
                            locked = false,
                            onClick = { onSelectSource(index) },
                        )
                    }
                    HorizontalDivider(Modifier.padding(vertical = 6.dp))
                }
            }
        }
        item(key = "__all__") {
            SidebarRow(
                text = allText,
                selected = state.selectedGroupIndex == -1 && !state.favoritesOnly,
                locked = false,
                onClick = { onSelectGroup(LiveChannelGroup().apply { groupIndex = -1 }) },
            )
        }
        item(key = "__favorites__") {
            SidebarRow(
                text = favoritesText + " (" + state.favorites.size + ")",
                selected = state.favoritesOnly,
                locked = false,
                onClick = onToggleFavorites,
            )
        }
        items(state.groups, key = { "g" + it.groupIndex }) { group ->
            val locked = group.groupPassword.orEmpty().isNotEmpty() &&
                group.groupIndex !in state.confirmedGroups
            SidebarRow(
                text = group.groupName.orEmpty().ifBlank { "未命名分组" },
                selected = group.groupIndex == state.selectedGroupIndex,
                locked = locked,
                onClick = { onSelectGroup(group) },
            )
        }
        if (state.groups.isEmpty() && !state.loading) {
            item(key = "__empty__") {
                Column(
                    Modifier.fillMaxWidth().padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = stringResource(Res.string.live_epg_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = onReload) {
                        Text(stringResource(Res.string.common_refresh))
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
    )
}

@Composable
private fun SidebarRow(
    text: String,
    selected: Boolean,
    locked: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = if (selected) {
                MaterialTheme.colorScheme.onSecondaryContainer
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (locked) {
            Image(
                painter = painterResource(Res.drawable.icon_lock),
                contentDescription = "需要密码",
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

@Composable
private fun VerticalDividerSoft() {
    Box(
        Modifier
            .width(1.dp)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
    )
}

// ------------------------------------------------------------------
// 中间：搜索 + 频道网格
// ------------------------------------------------------------------

@Composable
private fun LiveChannelGrid(
    state: DesktopLiveUiState,
    onQueryChange: (String) -> Unit,
    onPickChannel: (LiveChannelItem) -> Unit,
    onOpenEpg: (LiveChannelItem) -> Unit,
    onToggleFavorite: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val query = state.query.trim()
    val channels = remember(
        state.groups,
        state.selectedGroupIndex,
        state.favoritesOnly,
        state.favorites,
        query,
    ) {
        val pool = if (state.favoritesOnly) {
            state.groups.flatMap { it.liveChannels.orEmpty() }
                .filter { it.channelName.orEmpty() in state.favorites }
        } else {
            state.groups.flatMap { it.liveChannels.orEmpty() }
        }
        if (query.isNotEmpty()) {
            pool.filter { it.channelName.orEmpty().contains(query, ignoreCase = true) }
        } else if (!state.favoritesOnly && state.selectedGroupIndex != -1) {
            state.groups.firstOrNull { it.groupIndex == state.selectedGroupIndex }
                ?.liveChannels.orEmpty().orEmpty()
        } else {
            pool
        }.distinctBy { it.channelName + "_" + it.channelIndex }
    }
    val epgText = stringResource(Res.string.live_epg)

    Column(modifier.fillMaxSize()) {
        OutlinedTextField(
            value = state.query,
            onValueChange = onQueryChange,
            singleLine = true,
            placeholder = { Text(stringResource(Res.string.live_search_hint)) },
            leadingIcon = {
                Icon(
                    painter = painterResource(Res.drawable.ic_settings_sync),
                    contentDescription = stringResource(Res.string.common_search),
                    modifier = Modifier.size(18.dp),
                )
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        )
        if (state.loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                state.loading && channels.isEmpty() -> Hint(stringResource(Res.string.live_loading_channels))
                channels.isEmpty() -> Hint(
                    if (query.isNotEmpty()) "没有匹配的频道" else stringResource(Res.string.live_epg_empty)
                )
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(190.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(channels, key = { it.channelName + "_" + it.channelIndex }) { item ->
                        LiveChannelCard(
                            item = item,
                            playing = state.playing.channel?.channelName == item.channelName,
                            favorite = item.channelName.orEmpty() in state.favorites,
                            epgText = epgText,
                            onClick = { onPickChannel(item) },
                            onEpg = { onOpenEpg(item) },
                            onFavorite = { onToggleFavorite(item.channelName.orEmpty()) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveChannelCard(
    item: LiveChannelItem,
    playing: Boolean,
    favorite: Boolean,
    epgText: String,
    onClick: () -> Unit,
    onEpg: () -> Unit,
    onFavorite: () -> Unit,
) {
    val borderColor = if (playing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (playing) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val logo = item.channelLogo.orEmpty()
            if (logo.isNotBlank()) {
                AsyncImage(
                    model = ImageRequest.Builder(LocalPlatformContext.current)
                        .data(logo)
                        .build(),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(40.dp).clip(RoundedCornerShape(6.dp)),
                )
                Spacer(Modifier.width(8.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = item.channelName.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (playing) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = (item.channelSourceNames?.firstOrNull().orEmpty().ifBlank { "线路 1" }) +
                        " · " + item.channelUrls.orEmpty().count { it.isNotBlank() } + " 条",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
            TextButton(
                onClick = onEpg,
                contentPadding = PaddingValues(horizontal = 5.dp, vertical = 2.dp),
            ) {
                Text(
                    text = epgText,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (playing) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                )
            }
            Icon(
                painter = painterResource(
                    if (favorite) Res.drawable.ic_tab_collect_filled else Res.drawable.ic_tab_collect,
                ),
                contentDescription = stringResource(Res.string.live_favorite),
                tint = if (favorite) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                },
                modifier = Modifier
                    .size(22.dp)
                    .clickable(onClick = onFavorite),
            )
        }
    }
}

// ------------------------------------------------------------------
// 右侧：EPG 侧栏
// ------------------------------------------------------------------

@Composable
private fun LiveEpgPanel(
    epg: DesktopLiveEpgPanel,
    onClose: () -> Unit,
    onDateChange: (LocalDate) -> Unit,
    onLineChange: (Int) -> Unit,
    onPlayLive: (LiveChannelItem) -> Unit,
    onPlayReplay: (DesktopLiveEpg.Program) -> Unit,
    modifier: Modifier = Modifier,
) {
    val channel = epg.channel
    val lines = channel?.channelUrls.orEmpty()
    val now = System.currentTimeMillis()
    Column(modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(Res.string.live_epg_of, channel?.channelName.orEmpty()),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onClose) {
                Text("关闭")
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            TextButton(onClick = { onDateChange(epg.date.minusDays(1)) }) {
                Text(stringResource(Res.string.live_prev_day))
            }
            TextButton(onClick = { onDateChange(LocalDate.now()) }) {
                Text(stringResource(Res.string.live_today))
            }
            TextButton(onClick = { onDateChange(epg.date.plusDays(1)) }) {
                Text(stringResource(Res.string.live_next_day))
            }
            Text(
                text = if (epg.date == LocalDate.now()) {
                    epg.date.format(EPG_DAY)
                } else {
                    epg.date.format(EPG_DAY)
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (lines.count { it.isNotBlank() } > 1) {
            Text(
                text = stringResource(Res.string.live_replay_line),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                lines.forEachIndexed { index, line ->
                    if (line.isBlank()) return@forEachIndexed
                    TextButton(onClick = { onLineChange(index) }) {
                        Text(
                            text = channel?.channelSourceNames?.getOrNull(index)
                                ?.takeIf { it.isNotBlank() } ?: ("线路 " + (index + 1)),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (index == epg.lineIndex) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 6.dp))
        if (epg.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (epg.programs.isEmpty() && !epg.loading) {
                Hint(stringResource(Res.string.live_epg_empty))
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(epg.programs, key = { it.title + "_" + it.startMs }) { program ->
                        val live = program.isLive(now)
                        val catchup = program.isPast(now) &&
                            channel != null && DesktopLiveEpg.canCatchup(channel, epg.lineIndex)
                        val enabled = live || catchup
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (live) {
                                        MaterialTheme.colorScheme.secondaryContainer
                                    } else {
                                        Color.Transparent
                                    },
                                )
                                .clickable(enabled = enabled) {
                                    if (live && channel != null) {
                                        onPlayLive(channel)
                                    } else if (catchup) {
                                        onPlayReplay(program)
                                    }
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = epgTime(program.startMs) + " - " + epgTime(program.endMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.width(92.dp),
                            )
                            Text(
                                text = program.title,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (enabled) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                },
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (live) {
                                Text(
                                    text = stringResource(Res.string.live_now_playing),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            } else if (catchup) {
                                Text(
                                    text = stringResource(Res.string.live_replaying),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------
// 对话框
// ------------------------------------------------------------------

@Composable
private fun LivePasswordDialog(
    title: String,
    input: String,
    error: Boolean,
    onInput: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AVBoxAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.live_password_title)) },
        text = {
            Column {
                Text(title)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = input,
                    onValueChange = onInput,
                    singleLine = true,
                    isError = error,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    label = { Text(stringResource(Res.string.live_password_hint)) },
                    supportingText = if (error) {
                        { Text(stringResource(Res.string.live_wrong_password)) }
                    } else {
                        null
                    },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(stringResource(Res.string.common_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.common_cancel)) }
        },
    )
}

// ------------------------------------------------------------------
// 全屏态：频道列表入口 + 抽屉（全屏时仍要能选台）
// ------------------------------------------------------------------

@Composable
private fun FullscreenChannelControls(
    drawerOpen: Boolean,
    onToggleDrawer: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = Color.Black.copy(alpha = 0.55f),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onToggleDrawer) {
                    Icon(
                        painter = painterResource(Res.drawable.player_ic_menu_episodes),
                        contentDescription = stringResource(Res.string.live_all_channels),
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Text(
                    text = stringResource(Res.string.live_all_channels),
                    color = Color.White,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(end = 12.dp),
                )
            }
        }
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = Color.Black.copy(alpha = 0.55f),
        ) {
            IconButton(onClick = onExit) {
                Icon(
                    painter = painterResource(Res.drawable.ic_arrow_left),
                    contentDescription = stringResource(Res.string.live_exit_fullscreen),
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun FullscreenChannelDrawer(
    state: DesktopLiveUiState,
    onSelectSource: (Int) -> Unit,
    onSelectGroup: (LiveChannelGroup) -> Unit,
    onToggleFavorites: () -> Unit,
    onPickChannel: (LiveChannelItem) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val query = state.query.trim()
    val channels = remember(
        state.groups,
        state.selectedGroupIndex,
        state.favoritesOnly,
        state.favorites,
        query,
    ) {
        val pool = if (state.favoritesOnly) {
            state.groups.flatMap { it.liveChannels.orEmpty() }
                .filter { it.channelName.orEmpty() in state.favorites }
        } else {
            state.groups.flatMap { it.liveChannels.orEmpty() }
        }
        (if (query.isNotEmpty()) {
            pool.filter { it.channelName.orEmpty().contains(query, ignoreCase = true) }
        } else if (!state.favoritesOnly && state.selectedGroupIndex != -1) {
            state.groups.firstOrNull { it.groupIndex == state.selectedGroupIndex }
                ?.liveChannels.orEmpty()
        } else {
            pool
        }).distinctBy { it.channelName + "_" + it.channelIndex }
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        shadowElevation = 12.dp,
        modifier = modifier.width(320.dp).heightIn(max = 520.dp),
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(Res.string.live_all_channels),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onClose) {
                    Text(stringResource(Res.string.common_cancel))
                }
            }
            HorizontalDivider()
            // 分组快捷切换（横向胶囊）
            LazyRow(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                item {
                    FilterChip(
                        selected = state.favoritesOnly,
                        onClick = onToggleFavorites,
                        label = { Text(stringResource(Res.string.live_favorites)) },
                    )
                }
                items(state.groups, key = { "dg" + it.groupIndex }) { group ->
                    FilterChip(
                        selected = !state.favoritesOnly && group.groupIndex == state.selectedGroupIndex,
                        onClick = { onSelectGroup(group) },
                        label = { Text(group.groupName.orEmpty().ifBlank { "未命名" }) },
                    )
                }
            }
            if (state.sources.size > 1) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    state.sources.forEachIndexed { index, source ->
                        TextButton(onClick = { onSelectSource(index) }) {
                            Text(
                                text = source.name.ifBlank { "源 " + (index + 1) },
                                color = if (index == state.sourceIndex) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
            }
            HorizontalDivider()
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(channels, key = { "dc" + it.channelName + "_" + it.channelIndex }) { item ->
                    val playing = state.playing.channel?.channelName == item.channelName
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (playing) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    Color.Transparent
                                },
                            )
                            .clickable { onPickChannel(item) }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = item.channelName.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (playing) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            painter = painterResource(
                                if (item.channelName.orEmpty() in state.favorites) {
                                    Res.drawable.ic_tab_collect_filled
                                } else {
                                    Res.drawable.ic_tab_collect
                                },
                            ),
                            contentDescription = stringResource(Res.string.live_favorite),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.size(18.dp).clickable {
                                onToggleFavorite(item.channelName.orEmpty())
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private val EPG_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")
private val EPG_DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd")

private fun epgTime(ms: Long): String =
    DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(ms).atZone(EPG_ZONE))
