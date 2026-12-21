package com.github.avbox.desktop.page

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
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
import com.github.avbox.ui.resources.ic_detail_search
import com.github.avbox.ui.resources.ic_settings_sync
import com.github.avbox.ui.resources.ic_tab_collect
import com.github.avbox.ui.resources.ic_tab_collect_filled
import com.github.avbox.ui.resources.icon_lock
import com.github.avbox.ui.resources.live_all_channels
import com.github.avbox.ui.resources.live_epg
import com.github.avbox.ui.resources.live_epg_empty
import com.github.avbox.ui.resources.live_epg_of
import com.github.avbox.ui.resources.live_exit_fullscreen
import com.github.avbox.ui.resources.live_favorite
import com.github.avbox.ui.resources.live_favorites
import com.github.avbox.ui.resources.live_line_index
import com.github.avbox.ui.resources.live_live_source
import com.github.avbox.ui.resources.live_loading_channels
import com.github.avbox.ui.resources.live_next_day
import com.github.avbox.ui.resources.live_now_playing
import com.github.avbox.ui.resources.live_on_air
import com.github.avbox.ui.resources.live_password_hint
import com.github.avbox.ui.resources.live_password_title
import com.github.avbox.ui.resources.live_please_select_channel
import com.github.avbox.ui.resources.live_prev_day
import com.github.avbox.ui.resources.live_replay_line
import com.github.avbox.ui.resources.live_replaying
import com.github.avbox.ui.resources.live_search_hint
import com.github.avbox.ui.resources.live_today
import com.github.avbox.ui.resources.live_wrong_password
import com.github.avbox.ui.resources.player_ic_close
import com.github.avbox.ui.resources.player_ic_menu_episodes
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 桌面端直播页：左侧分组 / 直播源 +（播放器舞台 + 正在播放信息卡）+ 频道网格 + EPG 侧栏。
 *
 * - 所有状态收敛到 [DesktopLiveController]，页面只读 state + 派发动作；
 * - 播放器内嵌并复用单个 mpv 内核，切台只 `loadfile`；
 * - 舞台区按 16:9 自适应主栏可用高度，右侧信息卡承载「正在播放 / 收藏 / 节目单」，
 *   避免旧版画面只占半宽、右侧大片留白；
 * - EPG 常驻侧栏而非 AlertDialog，切频道/日期/线路即时更新。
 */
@Composable
fun DesktopLivePage(
    repo: DesktopConfigRepository,
    client: DesktopSourceClient,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    onBack: (() -> Unit)? = null,
    // 全屏态要同步给窗口壳：只有窗口壳才知道该不该让出自绘标题栏（真全屏必须整窗无边框）
    onFullscreenChange: (Boolean) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val controller = remember { DesktopLiveController(repo, scope) }
    val state by controller.state.collectAsState()

    // 播放器在「页内舞台」与「全屏」两个位置间挪动时复用同一个实例：
    // movableContent 会保留 mpv 内核与 GL 上下文，进出全屏不再重新起播
    val playerSlot = remember {
        movableContentOf<LivePlayerSlot> { slot ->
            DesktopLivePlayerHost(
                playing = slot.playing,
                onToggleFullscreen = slot.onToggleFullscreen,
                onExitFullscreen = slot.onExitFullscreen,
                onNextSource = slot.onNextSource,
                fullscreen = slot.fullscreen,
                modifier = slot.modifier,
            )
        }
    }

    val startPad = contentPadding.calculateStartPadding(LocalLayoutDirection.current)
    val endPad = contentPadding.calculateEndPadding(LocalLayoutDirection.current)
    val bottomPad = contentPadding.calculateBottomPadding()

    // 离开页面时确保窗口全屏状态不残留
    DisposableEffect(Unit) {
        onDispose {
            controller.exitFullscreen()
            com.github.avbox.desktop.DesktopWindowHost.exitFullscreen?.invoke()
            onFullscreenChange(false)
        }
    }

    fun toggleFullscreen() {
        val next = !state.fullscreen
        controller.toggleFullscreen()
        val applied = com.github.avbox.desktop.DesktopWindowHost.toggleFullscreen?.invoke() ?: false
        onFullscreenChange(next)
        if (!applied && next) {
            // 没有窗口级全屏接缝时用页内全屏兜底（控制器状态已是 next）
            PlatformToast.show("已切换到页内全屏，按 Esc 退出")
        }
    }

    fun exitFullscreen() {
        controller.exitFullscreen()
        com.github.avbox.desktop.DesktopWindowHost.exitFullscreen?.invoke()
        onFullscreenChange(false)
    }

    // Esc：全屏时先退全屏，再按一次才离开直播页（避免一按 Esc 直接退出整页）
    PlatformBackHandler(enabled = state.fullscreen || onBack != null) {
        if (state.fullscreen) exitFullscreen() else onBack?.invoke()
    }

    if (state.fullscreen) {
        Box(Modifier.fillMaxSize()) {
            playerSlot(
                LivePlayerSlot(
                    playing = state.playing,
                    fullscreen = true,
                    modifier = Modifier.fillMaxSize(),
                    onToggleFullscreen = { exitFullscreen() },
                    onExitFullscreen = { exitFullscreen() },
                    onNextSource = { controller.nextSource() },
                ),
            )
            // 全屏也要能选台：右上角「频道列表」按钮 + 退出全屏（左上角留给播放器的标题层）
            FullscreenChannelControls(
                drawerOpen = state.channelDrawerOpen,
                onToggleDrawer = { controller.toggleChannelDrawer() },
                onExit = { exitFullscreen() },
                modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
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
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = 64.dp, end = 12.dp),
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
                modifier = Modifier.width(236.dp).fillMaxHeight(),
            )
            VerticalDividerSoft()
            Column(Modifier.weight(1f).fillMaxHeight()) {
                LiveStage(
                    state = state,
                    player = { playerModifier ->
                        playerSlot(
                            LivePlayerSlot(
                                playing = state.playing,
                                fullscreen = false,
                                modifier = playerModifier,
                                onToggleFullscreen = { toggleFullscreen() },
                                onExitFullscreen = { exitFullscreen() },
                                onNextSource = { controller.nextSource() },
                            ),
                        )
                    },
                    onToggleFavorite = { controller.toggleFavorite(it) },
                    onOpenEpg = { controller.openEpg(it) },
                    modifier = Modifier.fillMaxWidth().weight(0.75f),
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                LiveChannelGrid(
                    state = state,
                    onQueryChange = { controller.setQuery(it) },
                    onPickChannel = { controller.pickChannel(it) },
                    onOpenEpg = { controller.openEpg(it) },
                    onToggleFavorite = { controller.toggleFavorite(it) },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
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
                    modifier = Modifier.width(340.dp).fillMaxHeight(),
                )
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
    val sourceText = stringResource(Res.string.live_live_source)
    val allText = stringResource(Res.string.live_all_channels)
    val favoritesText = stringResource(Res.string.live_favorites)
    val playingName = state.playing.channel?.channelName
    val playingGroupIndex = remember(state.groups, playingName) {
        if (playingName.isNullOrBlank()) {
            null
        } else {
            state.groups.firstOrNull { group ->
                group.liveChannels.orEmpty().any { it.channelName == playingName }
            }?.groupIndex
        }
    }
    val totalChannels = remember(state.groups) {
        state.groups.sumOf { it.liveChannels?.size ?: 0 }
    }
    LazyColumn(
        modifier = modifier.padding(vertical = 8.dp, horizontal = 8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        if (state.sources.size > 1) {
            item(key = "__sources__") {
                Column(Modifier.padding(bottom = 6.dp)) {
                    SectionLabel(sourceText)
                    state.sources.forEachIndexed { index, source ->
                        SidebarRow(
                            text = source.name.ifBlank { "直播源 " + (index + 1) },
                            selected = index == state.sourceIndex,
                            locked = false,
                            playing = false,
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
                trailing = totalChannels.toString(),
                selected = state.selectedGroupIndex == -1 && !state.favoritesOnly,
                locked = false,
                playing = false,
                onClick = { onSelectGroup(LiveChannelGroup().apply { groupIndex = -1 }) },
            )
        }
        item(key = "__favorites__") {
            SidebarRow(
                text = favoritesText,
                trailing = state.favorites.size.toString(),
                selected = state.favoritesOnly,
                locked = false,
                playing = false,
                onClick = onToggleFavorites,
            )
        }
        items(state.groups, key = { "g" + it.groupIndex }) { group ->
            val locked = group.groupPassword.orEmpty().isNotEmpty() &&
                group.groupIndex !in state.confirmedGroups
            SidebarRow(
                text = group.groupName.orEmpty().ifBlank { "未命名分组" },
                trailing = (group.liveChannels?.size ?: 0).toString(),
                selected = group.groupIndex == state.selectedGroupIndex,
                locked = locked,
                playing = group.groupIndex == playingGroupIndex,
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
    playing: Boolean,
    onClick: () -> Unit,
    trailing: String? = null,
) {
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val background = when {
        selected -> MaterialTheme.colorScheme.secondaryContainer
        hovered -> MaterialTheme.colorScheme.surfaceContainerHighest
        else -> Color.Transparent
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(background)
            .hoverable(hover)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (playing) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
            Spacer(Modifier.width(7.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected || playing) FontWeight.Medium else FontWeight.Normal,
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
                contentDescription = stringResource(Res.string.live_password_title),
                modifier = Modifier.size(14.dp),
            )
        } else if (trailing != null) {
            Text(
                text = trailing,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) {
                    MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.75f)
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                },
                modifier = Modifier.padding(start = 6.dp),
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
// 舞台：播放器 + 正在播放信息卡
// ------------------------------------------------------------------

/** 播放器槽位：同一个 movableContent 在「页内舞台 / 全屏」间挪动时靠它换参数。 */
private data class LivePlayerSlot(
    val playing: DesktopLivePlaying,
    val fullscreen: Boolean,
    val modifier: Modifier,
    val onToggleFullscreen: () -> Unit,
    val onExitFullscreen: () -> Unit,
    val onNextSource: () -> Unit,
)

@Composable
private fun LiveStage(
    state: DesktopLiveUiState,
    player: @Composable (Modifier) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onOpenEpg: (LiveChannelItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val playing = state.playing
    val channel = playing.channel
    BoxWithConstraints(
        modifier.padding(horizontal = 14.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        // 主栏偏窄时收起右侧信息卡，把宽度让给画面（窄窗口下避免画面被挤成一条）
        val showInfoPanel = maxWidth >= 620.dp
        Row(
            Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                // 画面按 16:9 自适应可用高度；控制层叠在画面上，不再额外占高
                BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    val stageWidth = minOf(maxWidth, maxHeight * (16f / 9f)).coerceAtLeast(160.dp)
                    player(
                        Modifier
                            .width(stageWidth)
                            .shadow(16.dp, RoundedCornerShape(16.dp))
                            .clip(RoundedCornerShape(16.dp)),
                    )
                }
            }
            if (showInfoPanel) {
                NowPlayingPanel(
                    playing = playing,
                    favorite = channel?.channelName.orEmpty() in state.favorites,
                    onToggleFavorite = { channel?.channelName?.let(onToggleFavorite) },
                    onOpenEpg = { channel?.let(onOpenEpg) },
                    modifier = Modifier.width(252.dp).fillMaxHeight(),
                )
            }
        }
    }
}

@Composable
private fun NowPlayingPanel(
    playing: DesktopLivePlaying,
    favorite: Boolean,
    onToggleFavorite: () -> Unit,
    onOpenEpg: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val channel = playing.channel
    val lineCount = channel?.channelUrls.orEmpty().count { it.isNotBlank() }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(Modifier.fillMaxSize().padding(14.dp)) {
            Text(
                text = stringResource(Res.string.live_now_playing),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            if (channel == null) {
                Text(
                    text = stringResource(Res.string.live_please_select_channel),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "从左侧分组或下方频道列表选择频道",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                return@Column
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (channel.channelNum > 0) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Text(
                            text = channel.channelNum.toString(),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    text = channel.channelName.orEmpty(),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                LiveStatePill(replay = playing.replay)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(Res.string.live_line_index, playing.sourceIndex + 1, lineCount.coerceAtLeast(1)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                    onClick = onOpenEpg,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Text(stringResource(Res.string.live_epg), style = MaterialTheme.typography.labelLarge)
                }
                OutlinedButton(
                    onClick = onToggleFavorite,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Icon(
                        painter = painterResource(
                            if (favorite) Res.drawable.ic_tab_collect_filled else Res.drawable.ic_tab_collect,
                        ),
                        contentDescription = stringResource(Res.string.live_favorite),
                        tint = if (favorite) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = if (favorite) "已收藏" else "收藏",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = "双击画面全屏 · 空格 播放/暂停",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            )
        }
    }
}

@Composable
private fun LiveStatePill(replay: Boolean) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = if (replay) {
            MaterialTheme.colorScheme.tertiaryContainer
        } else {
            MaterialTheme.colorScheme.errorContainer
        },
    ) {
        Text(
            text = stringResource(if (replay) Res.string.live_replaying else Res.string.live_on_air),
            fontSize = 11.sp,
            color = if (replay) {
                MaterialTheme.colorScheme.onTertiaryContainer
            } else {
                MaterialTheme.colorScheme.onErrorContainer
            },
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }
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
                ?.liveChannels.orEmpty()
        } else {
            pool
        }.distinctBy { it.channelName + "_" + it.channelIndex }
    }
    val epgText = stringResource(Res.string.live_epg)
    val gridState = rememberLazyGridState()
    // 切分组 / 切收藏视图后回到列表顶部，避免停在上一个分组的滚动位置
    LaunchedEffect(state.selectedGroupIndex, state.favoritesOnly) {
        gridState.scrollToItem(0)
    }

    Column(modifier) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = state.query,
                onValueChange = onQueryChange,
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                textStyle = MaterialTheme.typography.bodyMedium,
                placeholder = { Text(stringResource(Res.string.live_search_hint)) },
                leadingIcon = {
                    Icon(
                        painter = painterResource(Res.drawable.ic_detail_search),
                        contentDescription = stringResource(Res.string.common_search),
                        modifier = Modifier.size(18.dp),
                    )
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = "共 " + channels.size + " 个频道",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Box(Modifier.height(2.dp).fillMaxWidth()) {
            if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                state.loading && channels.isEmpty() -> Hint(stringResource(Res.string.live_loading_channels))
                channels.isEmpty() -> Hint(
                    if (query.isNotEmpty()) "没有匹配的频道" else stringResource(Res.string.live_epg_empty)
                )
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(210.dp),
                    state = gridState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(14.dp),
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
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val shape = RoundedCornerShape(14.dp)
    val lineCount = item.channelUrls.orEmpty().count { it.isNotBlank() }
    val sourceName = item.channelSourceNames?.firstOrNull()
        ?.takeIf { it.isNotBlank() } ?: "线路 1"
    Surface(
        shape = shape,
        color = when {
            playing -> MaterialTheme.colorScheme.primaryContainer
            hovered -> MaterialTheme.colorScheme.surfaceContainerHighest
            else -> MaterialTheme.colorScheme.surfaceContainerHigh
        },
        border = if (playing) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)) else null,
        modifier = Modifier
            .clip(shape)
            .hoverable(hover)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChannelLogo(item = item, playing = playing)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = item.channelName.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (playing) FontWeight.Bold else FontWeight.Normal,
                        color = if (playing) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (playing) {
                        Spacer(Modifier.width(5.dp))
                        Box(
                            Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = sourceName + " · " + lineCount + " 条线路",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (playing) {
                            MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f)
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = epgText,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (playing) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(onClick = onEpg)
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
            }
            Spacer(Modifier.width(4.dp))
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onFavorite),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(
                        if (favorite) Res.drawable.ic_tab_collect_filled else Res.drawable.ic_tab_collect,
                    ),
                    contentDescription = stringResource(Res.string.live_favorite),
                    tint = when {
                        favorite -> MaterialTheme.colorScheme.primary
                        playing -> MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.65f)
                        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    },
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun ChannelLogo(item: LiveChannelItem, playing: Boolean) {
    val logo = item.channelLogo.orEmpty()
    val shape = RoundedCornerShape(8.dp)
    if (logo.isNotBlank()) {
        AsyncImage(
            model = ImageRequest.Builder(LocalPlatformContext.current)
                .data(logo)
                .build(),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(38.dp).clip(shape),
        )
    } else {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(shape)
                .background(
                    if (playing) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = item.channelName.orEmpty().take(1),
                style = MaterialTheme.typography.titleSmall,
                color = if (playing) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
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
            IconButton(onClick = onClose) {
                Icon(
                    painter = painterResource(Res.drawable.player_ic_close),
                    contentDescription = "关闭节目单",
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            TextButton(onClick = { onDateChange(epg.date.minusDays(1)) }) {
                Text(stringResource(Res.string.live_prev_day), style = MaterialTheme.typography.labelMedium)
            }
            TextButton(onClick = { onDateChange(LocalDate.now()) }) {
                Text(stringResource(Res.string.live_today), style = MaterialTheme.typography.labelMedium)
            }
            TextButton(onClick = { onDateChange(epg.date.plusDays(1)) }) {
                Text(stringResource(Res.string.live_next_day), style = MaterialTheme.typography.labelMedium)
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = epg.date.format(EPG_DAY),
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
                Modifier.fillMaxWidth().padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                lines.forEachIndexed { index, line ->
                    if (line.isBlank()) return@forEachIndexed
                    FilterChip(
                        selected = index == epg.lineIndex,
                        onClick = { onLineChange(index) },
                        label = {
                            Text(
                                text = channel?.channelSourceNames?.getOrNull(index)
                                    ?.takeIf { it.isNotBlank() } ?: ("线路 " + (index + 1)),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        },
                    )
                }
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 6.dp))
        if (epg.loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 4.dp))
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (epg.programs.isEmpty() && !epg.loading) {
                Hint(epg.error ?: stringResource(Res.string.live_epg_empty))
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
                        Column(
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
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = epgTime(program.startMs) + " - " + epgTime(program.endMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.width(90.dp),
                                )
                                Text(
                                    text = program.title,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = if (live) FontWeight.Medium else FontWeight.Normal,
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
                                        modifier = Modifier.padding(start = 6.dp),
                                    )
                                } else if (catchup) {
                                    Text(
                                        text = stringResource(Res.string.live_replaying),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(start = 6.dp),
                                    )
                                }
                            }
                            if (live) {
                                val total = (program.endMs - program.startMs).coerceAtLeast(1L)
                                val fraction = ((now - program.startMs).toFloat() / total).coerceIn(0f, 1f)
                                LinearProgressIndicator(
                                    progress = { fraction },
                                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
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
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        shadowElevation = 12.dp,
        modifier = modifier.width(330.dp).heightIn(max = 540.dp),
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(Res.string.live_all_channels),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onClose) {
                    Icon(
                        painter = painterResource(Res.drawable.player_ic_close),
                        contentDescription = "关闭频道列表",
                        modifier = Modifier.size(18.dp),
                    )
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
                        FilterChip(
                            selected = index == state.sourceIndex,
                            onClick = { onSelectSource(index) },
                            label = {
                                Text(
                                    text = source.name.ifBlank { "源 " + (index + 1) },
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            },
                        )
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
                    val favorite = item.channelName.orEmpty() in state.favorites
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
                            .padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = item.channelName.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (playing) FontWeight.Medium else FontWeight.Normal,
                            color = if (playing) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .clickable { onToggleFavorite(item.channelName.orEmpty()) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(
                                    if (favorite) {
                                        Res.drawable.ic_tab_collect_filled
                                    } else {
                                        Res.drawable.ic_tab_collect
                                    },
                                ),
                                contentDescription = stringResource(Res.string.live_favorite),
                                tint = if (favorite) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                                },
                                modifier = Modifier.size(18.dp),
                            )
                        }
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
