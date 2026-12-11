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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.avbox.desktop.data.DesktopConfigRepository
import com.github.avbox.desktop.data.DesktopLiveEpg
import com.github.avbox.desktop.data.DesktopLiveParser
import com.github.avbox.desktop.data.DesktopSourceClient
import com.github.avbox.osc.bean.LiveChannelGroup
import com.github.avbox.osc.bean.LiveChannelItem
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.ui.components.AVBoxAlertDialog
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.components.TopBarActionBox
import com.github.avbox.osc.ui.platform.PlatformToast
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.common_back
import com.github.avbox.ui.resources.common_cancel
import com.github.avbox.ui.resources.common_confirm
import com.github.avbox.ui.resources.common_live
import com.github.avbox.ui.resources.ic_arrow_left
import com.github.avbox.ui.resources.ic_settings_sync
import com.github.avbox.ui.resources.icon_lock
import com.github.avbox.ui.resources.live_epg
import com.github.avbox.ui.resources.live_epg_empty
import com.github.avbox.ui.resources.live_epg_of
import com.github.avbox.ui.resources.live_now_playing
import com.github.avbox.ui.resources.live_password_hint
import com.github.avbox.ui.resources.live_password_title
import com.github.avbox.ui.resources.live_replaying
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.jetbrains.compose.resources.stringResource

/**
 * 桌面端直播页：左侧分组，右侧频道网格。
 *
 * 频道数据来自配置里的 `lives`（由 [DesktopConfigRepository] 解析），
 * 点击频道直接把流地址与 headers 交给独立播放窗口的直播模式，不做站点解析。
 */
@Composable
fun DesktopLivePage(
    repo: DesktopConfigRepository,
    client: DesktopSourceClient,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    /** 作为独立入口打开时显示返回按钮；null 表示嵌在导航 tab 里。 */
    onBack: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val startPad = contentPadding.calculateStartPadding(LocalLayoutDirection.current)
    val endPad = contentPadding.calculateEndPadding(LocalLayoutDirection.current)
    val bottomPad = contentPadding.calculateBottomPadding()

    var groups by remember { mutableStateOf(repo.liveGroups()) }
    // 配置 `lives` 数组里的多个直播源（如 [{name:"A",url},{name:"B",url}]），多于一个时左侧显示切换
    var liveSources by remember { mutableStateOf(repo.liveSources()) }
    var liveSourceIndex by remember { mutableStateOf(repo.liveSourceIndex) }
    var selectedIndex by remember { mutableStateOf(groups.firstOrNull()?.groupIndex ?: -1) }
    var refreshing by remember { mutableStateOf(false) }
    var confirmedGroups by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var pendingGroup by remember { mutableStateOf<LiveChannelGroup?>(null) }
    var passwordInput by remember { mutableStateOf("") }
    var epgChannel by remember { mutableStateOf<LiveChannelItem?>(null) }
    var epgPrograms by remember { mutableStateOf<List<DesktopLiveEpg.Program>>(emptyList()) }
    var epgLoading by remember { mutableStateOf(false) }
    var epgError by remember { mutableStateOf<String?>(null) }
    var epgDate by remember { mutableStateOf(LocalDate.now()) }
    var epgLineIndex by remember { mutableStateOf(0) }
    var channelChooser by remember { mutableStateOf<LiveChannelItem?>(null) }
    val epgEmptyText = stringResource(Res.string.live_epg_empty)

    // Esc / 返回键退出直播入口
    com.github.avbox.osc.ui.platform.PlatformBackHandler(enabled = onBack != null) {
        onBack?.invoke()
    }

    fun reload(forceNetwork: Boolean) {
        if (refreshing) return
        refreshing = true
        scope.launch {
            val result = repo.load(useCache = !forceNetwork)
            groups = repo.liveGroups()
            liveSources = repo.liveSources()
            liveSourceIndex = repo.liveSourceIndex
            if (selectedIndex !in groups.map { it.groupIndex }) {
                selectedIndex = groups.firstOrNull()?.groupIndex ?: -1
            }
            refreshing = false
            result.onFailure { PlatformToast.show("直播配置加载失败：" + (it.message ?: "未知错误")) }
        }
    }

    // 进入页面时若配置还没加载过，补一次；已有站点配置则直接用当前 lives
    LaunchedEffect(Unit) {
        if (groups.isEmpty()) reload(forceNetwork = false)
    }

    fun play(item: LiveChannelItem, playbackUrl: String? = null, sourceIndex: Int = 0) {
        val url = playbackUrl
            ?: item.channelUrls?.getOrNull(sourceIndex)?.takeIf { it.isNotBlank() }
            ?: item.channelUrls?.firstOrNull { it.isNotBlank() }
        if (url.isNullOrBlank()) {
            PlatformToast.show("该频道没有可播放地址")
            return
        }
        val name = item.channelName.orEmpty().ifBlank { "直播" }
        DesktopPlayerLauncher.open(
            PlayerLaunch(
                url = url,
                title = name,
                episodes = listOf(name to url),
                index = 0,
                client = client,
                source = repo.homeSource() ?: SourceBean(),
                playFlag = null,
                live = true,
                liveHeaders = item.headers,
            ),
        )
    }

    // 节目单：切频道 / 切日期时重新拉取
    LaunchedEffect(epgChannel, epgDate) {
        val channel = epgChannel ?: return@LaunchedEffect
        epgLoading = true
        epgError = null
        epgPrograms = emptyList()
        val programs = DesktopLiveEpg.load(channel, repo.defaultEpg(), epgDate)
        epgPrograms = programs
        epgLoading = false
        if (programs.isEmpty()) epgError = epgEmptyText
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
                contentDescription = if (refreshing) "刷新中…" else "刷新频道",
                onClick = { reload(forceNetwork = true) },
            )
        },
    ) { topPad, _ ->
        Row(
            Modifier
                .fillMaxSize()
                .padding(top = topPad, start = startPad, end = endPad, bottom = bottomPad),
        ) {
            LiveGroupList(
                groups = groups,
                selectedIndex = selectedIndex,
                confirmedGroups = confirmedGroups,
                sources = liveSources,
                activeSourceIndex = liveSourceIndex,
                onSelectSource = { index ->
                    repo.switchLiveSource(index)
                    liveSourceIndex = repo.liveSourceIndex
                    reload(forceNetwork = true)
                },
                onSelect = { group ->
                    val password = group.groupPassword.orEmpty()
                    if (password.isNotEmpty() && group.groupIndex !in confirmedGroups) {
                        pendingGroup = group
                        passwordInput = ""
                    } else {
                        selectedIndex = group.groupIndex
                    }
                },
            )
            Box(Modifier.weight(1f).fillMaxHeight()) {
                val group = groups.firstOrNull { it.groupIndex == selectedIndex }
                val channels = group?.liveChannels.orEmpty()
                when {
                    refreshing && groups.isEmpty() -> Hint("正在加载直播频道…")
                    groups.isEmpty() -> Hint("暂无直播频道，请在配置中提供 lives 数据")
                    group == null || channels.isEmpty() -> Hint("该分组暂无频道")
                    else -> LazyVerticalGrid(
                        columns = GridCells.Adaptive(150.dp),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(channels, key = { it.channelName + "_" + it.channelIndex }) { item ->
                            LiveChannelCard(
                                item = item,
                                onClick = {
                                    val lines = item.channelUrls.orEmpty().count { it.isNotBlank() }
                                    if (lines > 1) {
                                        channelChooser = item
                                    } else {
                                        play(item)
                                    }
                                },
                                onEpg = {
                                    epgDate = LocalDate.now()
                                    epgLineIndex = item.channelUrls.orEmpty()
                                        .indexOfFirst { it.isNotBlank() }
                                        .coerceAtLeast(0)
                                    epgChannel = item
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    val group = pendingGroup
    if (group != null) {
        AVBoxAlertDialog(
            onDismissRequest = {
                pendingGroup = null
                passwordInput = ""
            },
            title = { Text(stringResource(Res.string.live_password_title)) },
            text = {
                Column {
                    Text(group.groupName.orEmpty())
                    Spacer(Modifier.height(10.dp))
                    androidx.compose.material3.OutlinedTextField(
                        value = passwordInput,
                        onValueChange = { passwordInput = it },
                        singleLine = true,
                        label = { Text(stringResource(Res.string.live_password_hint)) },
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (passwordInput == group.groupPassword.orEmpty()) {
                        confirmedGroups = confirmedGroups + group.groupIndex
                        selectedIndex = group.groupIndex
                        pendingGroup = null
                        passwordInput = ""
                    } else {
                        PlatformToast.show("密码错误")
                    }
                }) { Text(stringResource(Res.string.common_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingGroup = null
                    passwordInput = ""
                }) { Text(stringResource(Res.string.common_cancel)) }
            },
        )
    }

    val channelForEpg = epgChannel
    if (channelForEpg != null) {
        AVBoxAlertDialog(
            onDismissRequest = { epgChannel = null },
            title = { Text(stringResource(Res.string.live_epg_of, channelForEpg.channelName.orEmpty())) },
            text = {
                Column(Modifier.width(560.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        TextButton(onClick = { epgDate = epgDate.minusDays(1) }) { Text("前一天") }
                        TextButton(onClick = { epgDate = LocalDate.now() }) { Text("今天") }
                        TextButton(onClick = { epgDate = epgDate.plusDays(1) }) { Text("后一天") }
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = if (epgDate == LocalDate.now()) {
                                "今天 " + epgDate.format(EPG_DAY)
                            } else {
                                epgDate.format(EPG_DAY)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    val lines = channelForEpg.channelUrls.orEmpty()
                    if (lines.count { it.isNotBlank() } > 1) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "回看线路",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            lines.forEachIndexed { index, line ->
                                if (line.isBlank()) return@forEachIndexed
                                TextButton(onClick = { epgLineIndex = index }) {
                                    Text(
                                        text = channelForEpg.channelSourceNames
                                            ?.getOrNull(index)
                                            ?.takeIf { it.isNotBlank() }
                                            ?: ("线路 " + (index + 1)),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (index == epgLineIndex) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    )
                                }
                            }
                        }
                    }
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        if (epgLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        val error = epgError
                        if (error != null && !epgLoading) {
                            Text(
                                text = error,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 12.dp),
                            )
                        }
                        val now = System.currentTimeMillis()
                        epgPrograms.forEach { program ->
                            val live = program.isLive(now)
                            val catchup = program.isPast(now) &&
                                DesktopLiveEpg.canCatchup(channelForEpg, epgLineIndex)
                            val enabled = live || catchup
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(enabled = enabled) {
                                        if (live) {
                                            play(channelForEpg, sourceIndex = epgLineIndex)
                                            epgChannel = null
                                        } else if (catchup) {
                                            val replay = DesktopLiveEpg.catchupUrl(
                                                channelForEpg,
                                                program,
                                                epgLineIndex,
                                            )
                                            if (replay != null) {
                                                play(channelForEpg, replay)
                                                epgChannel = null
                                            }
                                        }
                                    }
                                    .background(
                                        if (live) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                                    )
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = epgTime(program.startMs) + " - " + epgTime(program.endMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.width(104.dp),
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
            },
            confirmButton = {
                TextButton(onClick = { epgChannel = null }) { Text("关闭") }
            },
        )
    }

    val chooser = channelChooser
    if (chooser != null) {
        AVBoxAlertDialog(
            onDismissRequest = { channelChooser = null },
            title = { Text("选择线路 · " + chooser.channelName.orEmpty()) },
            text = {
                Column(
                    Modifier
                        .width(460.dp)
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    chooser.channelUrls.orEmpty().forEachIndexed { index, line ->
                        if (line.isBlank()) return@forEachIndexed
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    channelChooser = null
                                    play(chooser, sourceIndex = index)
                                }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = chooser.channelSourceNames
                                    ?.getOrNull(index)
                                    ?.takeIf { it.isNotBlank() }
                                    ?: ("线路 " + (index + 1)),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.width(96.dp),
                            )
                            Text(
                                text = line,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { channelChooser = null }) {
                    Text(stringResource(Res.string.common_cancel))
                }
            },
        )
    }
}

private val EPG_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")
private val EPG_DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd")

private fun epgTime(ms: Long): String =
    DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(ms).atZone(EPG_ZONE))

@Composable
private fun LiveGroupList(
    groups: List<LiveChannelGroup>,
    selectedIndex: Int,
    confirmedGroups: Set<Int>,
    sources: List<DesktopLiveParser.LiveSource> = emptyList(),
    activeSourceIndex: Int = 0,
    onSelectSource: (Int) -> Unit = {},
    onSelect: (LiveChannelGroup) -> Unit,
) {
    LazyColumn(
        modifier = Modifier
            .width(200.dp)
            .fillMaxHeight()
            .padding(vertical = 8.dp, horizontal = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (sources.size > 1) {
            item(key = "__live_sources__") {
                Column(Modifier.padding(bottom = 4.dp)) {
                    Text(
                        text = "直播源",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                    sources.forEachIndexed { index, source ->
                        val active = index == activeSourceIndex
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (active) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        Color.Transparent
                                    },
                                )
                                .clickable { onSelectSource(index) }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = source.name.ifBlank { "直播源 " + (index + 1) },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (active) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 6.dp))
                }
            }
        }
        items(groups, key = { it.groupIndex }) { group ->
            val selected = group.groupIndex == selectedIndex
            val locked = group.groupPassword.orEmpty().isNotEmpty() &&
                group.groupIndex !in confirmedGroups
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                    )
                    .clickable { onSelect(group) }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = group.groupName.orEmpty().ifBlank { "未命名分组" },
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
    }
}

@Composable
private fun LiveChannelCard(
    item: LiveChannelItem,
    onClick: () -> Unit,
    onEpg: (() -> Unit)? = null,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = item.channelName.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "线路 " + item.sourceNum.coerceAtLeast(1),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            if (onEpg != null) {
                TextButton(
                    onClick = onEpg,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = stringResource(Res.string.live_epg),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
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
