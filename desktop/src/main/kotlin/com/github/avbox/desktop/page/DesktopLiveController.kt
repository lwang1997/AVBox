package com.github.avbox.desktop.page

import com.github.avbox.desktop.data.DesktopConfigRepository
import com.github.avbox.desktop.data.DesktopLiveEpg
import com.github.avbox.desktop.data.DesktopLiveParser
import com.github.avbox.osc.bean.LiveChannelGroup
import com.github.avbox.osc.bean.LiveChannelItem
import com.github.avbox.osc.ui.platform.PlatformToast
import com.github.avbox.osc.util.KV
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

/** 节目单侧栏状态（旧版是 AlertDialog，重做后常驻右侧，点频道直接切换）。 */
internal data class DesktopLiveEpgPanel(
    val visible: Boolean = false,
    val channel: LiveChannelItem? = null,
    val date: LocalDate = LocalDate.now(),
    val lineIndex: Int = 0,
    val programs: List<DesktopLiveEpg.Program> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
)

/** 当前播放的频道（播放器宿主只吃 url/headers，切台靠 generation 强制重载）。 */
internal data class DesktopLivePlaying(
    val channel: LiveChannelItem? = null,
    val url: String = "",
    val headers: Map<String, String> = emptyMap(),
    val sourceIndex: Int = 0,
    /** true = 正在播 EPG 回看地址，播放器角标显示「回看中」而非「直播中」。 */
    val replay: Boolean = false,
    val generation: Long = 0L,
)

/** 直播页唯一状态源：UI 只读，所有变更走 [DesktopLiveController]。 */
internal data class DesktopLiveUiState(
    val groups: List<LiveChannelGroup> = emptyList(),
    val sources: List<DesktopLiveParser.LiveSource> = emptyList(),
    val sourceIndex: Int = 0,
    val selectedGroupIndex: Int = -1,
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val query: String = "",
    /** true = 频道网格只显示收藏频道（左侧「我的收藏」入口）。 */
    val favoritesOnly: Boolean = false,
    val confirmedGroups: Set<Int> = emptySet(),
    val pendingGroup: LiveChannelGroup? = null,
    val passwordInput: String = "",
    val passwordError: Boolean = false,
    val epg: DesktopLiveEpgPanel = DesktopLiveEpgPanel(),
    val playing: DesktopLivePlaying = DesktopLivePlaying(),
    val fullscreen: Boolean = false,
    /** 全屏态下频道列表抽屉是否展开（全屏时仍要能选台）。 */
    val channelDrawerOpen: Boolean = false,
    val favorites: Set<String> = emptySet(),
)

/**
 * 桌面直播页状态机（桌面端无 ViewModel 层，沿用 [DesktopDetailHost] 的手写控制器惯例）。
 *
 * 旧版 `DesktopLivePage` 用 12 个局部 `mutableStateOf` 各管一摊，切源后 `selectedIndex`
 * 还指向旧分组、EPG 密码线路三套对话框互相打架。这里把状态收敛成单一 [DesktopLiveUiState]，
 * 页面只渲染 + 派发动作，切源/换台/EPG 的时序都在控制器里串行处理。
 */
internal class DesktopLiveController(
    private val repo: DesktopConfigRepository,
    private val scope: CoroutineScope,
    private val onMessage: (String) -> Unit = { PlatformToast.show(it) },
) {
    private val _state = MutableStateFlow(DesktopLiveUiState())
    val state: StateFlow<DesktopLiveUiState> = _state.asStateFlow()

    private var loadRequestId = 0
    private var epgRequestId = 0

    init {
        val groups = repo.liveGroups()
        _state.value = DesktopLiveUiState(
            groups = groups,
            sources = repo.liveSources(),
            sourceIndex = repo.liveSourceIndex,
            selectedGroupIndex = groups.firstOrNull()?.groupIndex ?: -1,
            favorites = loadFavorites(),
        )
        if (groups.isEmpty()) reload(forceNetwork = false)
    }

    private fun update(transform: (DesktopLiveUiState) -> DesktopLiveUiState) {
        _state.update(transform)
    }

    // ------------------------------------------------------------------
    // 配置 / 直播源
    // ------------------------------------------------------------------

    fun reload(forceNetwork: Boolean) {
        val current = _state.value
        if (current.refreshing) return
        val requestId = ++loadRequestId
        update { it.copy(refreshing = true, loading = it.groups.isEmpty()) }
        scope.launch {
            val result = runCatching { repo.load(useCache = !forceNetwork) }
            if (requestId != loadRequestId) return@launch
            val groups = repo.liveGroups()
            val sources = repo.liveSources()
            val selected = current.selectedGroupIndex.takeIf { idx ->
                groups.any { it.groupIndex == idx }
            } ?: groups.firstOrNull()?.groupIndex ?: -1
            update {
                it.copy(
                    groups = groups,
                    sources = sources,
                    sourceIndex = repo.liveSourceIndex,
                    selectedGroupIndex = selected,
                    refreshing = false,
                    loading = false,
                    // 分组结构变了：已确认的密码组要按 groupIndex 重新核对，避免换源后残留解锁态
                    confirmedGroups = it.confirmedGroups.filter { idx -> groups.any { g -> g.groupIndex == idx } }.toSet(),
                )
            }
            result.exceptionOrNull()?.let { onMessage("直播配置加载失败：" + (it.message ?: "未知错误")) }
        }
    }

    /** 切换内联直播源：先改 KV，再强制刷新，并重置选中分组到新源首组（旧版错位点就在这里）。 */
    fun selectSource(index: Int) {
        val current = _state.value
        if (index == current.sourceIndex || index !in current.sources.indices) return
        repo.switchLiveSource(index)
        update {
            it.copy(
                sourceIndex = repo.liveSourceIndex,
                selectedGroupIndex = -1,
                confirmedGroups = emptySet(),
                playing = DesktopLivePlaying(),
                epg = DesktopLiveEpgPanel(),
                pendingGroup = null,
            )
        }
        reload(forceNetwork = true)
    }

    fun selectGroup(group: LiveChannelGroup) {
        val password = group.groupPassword.orEmpty()
        if (password.isNotEmpty() && group.groupIndex !in _state.value.confirmedGroups) {
            update {
                it.copy(
                    pendingGroup = group,
                    passwordInput = "",
                    passwordError = false,
                    favoritesOnly = false,
                )
            }
            return
        }
        update { it.copy(selectedGroupIndex = group.groupIndex, favoritesOnly = false) }
    }

    /** 切换「我的收藏」视图；再次点击回到全部分组。 */
    fun toggleFavoritesOnly() {
        val next = !_state.value.favoritesOnly
        update {
            it.copy(
                favoritesOnly = next,
                selectedGroupIndex = -1,
                query = "",
            )
        }
    }

    fun onPasswordInput(value: String) {
        update { it.copy(passwordInput = value, passwordError = false) }
    }

    fun confirmPassword() {
        val state = _state.value
        val group = state.pendingGroup ?: return
        if (state.passwordInput == group.groupPassword.orEmpty()) {
            update {
                it.copy(
                    confirmedGroups = it.confirmedGroups + group.groupIndex,
                    selectedGroupIndex = group.groupIndex,
                    pendingGroup = null,
                    passwordInput = "",
                    passwordError = false,
                )
            }
        } else {
            update { it.copy(passwordError = true) }
        }
    }

    fun dismissPassword() {
        update { it.copy(pendingGroup = null, passwordInput = "", passwordError = false) }
    }

    fun setQuery(query: String) {
        update { it.copy(query = query) }
    }

    // ------------------------------------------------------------------
    // 播放 / 线路
    // ------------------------------------------------------------------

    /** 点频道直接播第一条可用线路（与手机端一致，不再弹线路选择框）。 */
    fun pickChannel(item: LiveChannelItem) {
        play(item, item.channelUrls?.indexOfFirst { it.isNotBlank() }?.coerceAtLeast(0) ?: 0)
    }

    /**
     * 播放器「线路 X/N」按钮：切到下一条可用线路并立即重播。
     * 与手机端 `playNextSource()` 的循环语义一致（到末尾回到第一条）。
     */
    fun nextSource() {
        val current = _state.value.playing
        val item = current.channel ?: return
        val urls = item.channelUrls.orEmpty()
        val usable = urls.indices.filter { urls[it].isNotBlank() }
        if (usable.size <= 1) return
        val pos = usable.indexOf(current.sourceIndex).let { if (it < 0) 0 else it }
        val next = usable[(pos + 1) % usable.size]
        play(item, next)
    }

    fun play(item: LiveChannelItem, sourceIndex: Int) {
        val url = item.channelUrls?.getOrNull(sourceIndex)?.takeIf { it.isNotBlank() }
            ?: item.channelUrls?.firstOrNull { it.isNotBlank() }
        if (url.isNullOrBlank()) {
            onMessage("该频道没有可播放地址")
            return
        }
        val current = _state.value
        // EPG 面板开着时，切台同步切到当前频道（否则出现「播 CCTV-4、节目单还停在 CCTV-1」）
        val epgChannelChanged = current.epg.visible &&
            current.epg.channel?.channelName != item.channelName
        update {
            it.copy(
                playing = DesktopLivePlaying(
                    channel = item,
                    url = url,
                    headers = item.headers,
                    sourceIndex = sourceIndex,
                    replay = false,
                    // 同频道同线路再点一次也要重载（相当于「重新播放」）
                    generation = current.playing.generation + 1,
                ),
                epg = if (epgChannelChanged) {
                    it.epg.copy(channel = item, lineIndex = sourceIndex)
                } else {
                    it.epg
                },
                // 选台后收起全屏频道抽屉，回到画面
                channelDrawerOpen = false,
            )
        }
        if (epgChannelChanged) loadEpg(item, current.epg.date, sourceIndex)
    }

    /** 用回看地址播放（EPG 节目单点历史节目）。 */
    fun playReplay(item: LiveChannelItem, url: String, sourceIndex: Int) {
        val current = _state.value
        update {
            it.copy(
                playing = DesktopLivePlaying(
                    channel = item,
                    url = url,
                    headers = item.headers,
                    sourceIndex = sourceIndex,
                    replay = true,
                    generation = current.playing.generation + 1,
                ),
                epg = it.epg.copy(visible = false),
            )
        }
    }

    fun toggleFullscreen() {
        update { it.copy(fullscreen = !it.fullscreen, channelDrawerOpen = false) }
    }

    fun exitFullscreen() {
        if (_state.value.fullscreen) {
            update { it.copy(fullscreen = false, channelDrawerOpen = false) }
        }
    }

    fun toggleChannelDrawer() {
        update { it.copy(channelDrawerOpen = !it.channelDrawerOpen) }
    }

    fun closeChannelDrawer() {
        if (_state.value.channelDrawerOpen) update { it.copy(channelDrawerOpen = false) }
    }

    // ------------------------------------------------------------------
    // EPG 侧栏
    // ------------------------------------------------------------------

    fun openEpg(item: LiveChannelItem) {
        val lineIndex = item.channelUrls?.indexOfFirst { it.isNotBlank() }?.coerceAtLeast(0) ?: 0
        update {
            it.copy(
                epg = DesktopLiveEpgPanel(
                    visible = true,
                    channel = item,
                    date = LocalDate.now(),
                    lineIndex = lineIndex,
                ),
            )
        }
        loadEpg(item, LocalDate.now(), lineIndex)
    }

    fun closeEpg() {
        update { it.copy(epg = it.epg.copy(visible = false)) }
    }

    fun setEpgDate(date: LocalDate) {
        val epg = _state.value.epg
        val channel = epg.channel ?: return
        update { it.copy(epg = it.epg.copy(date = date)) }
        loadEpg(channel, date, epg.lineIndex)
    }

    fun setEpgLine(index: Int) {
        val epg = _state.value.epg
        val channel = epg.channel ?: return
        update { it.copy(epg = it.epg.copy(lineIndex = index)) }
        loadEpg(channel, epg.date, index)
    }

    private fun loadEpg(item: LiveChannelItem, date: LocalDate, lineIndex: Int) {
        val requestId = ++epgRequestId
        update { it.copy(epg = it.epg.copy(loading = true, error = null, programs = emptyList())) }
        scope.launch {
            val programs = runCatching {
                DesktopLiveEpg.load(item, repo.defaultEpg(), date)
            }.getOrDefault(emptyList())
            if (requestId != epgRequestId) return@launch
            update {
                it.copy(
                    epg = it.epg.copy(
                        programs = programs,
                        loading = false,
                        error = if (programs.isEmpty()) "暂无节目单" else null,
                    ),
                )
            }
        }
    }

    // ------------------------------------------------------------------
    // 收藏（桌面端本地 KV，与手机端直播收藏互不干扰）
    // ------------------------------------------------------------------

    fun toggleFavorite(channelName: String) {
        val current = _state.value.favorites
        val next = if (channelName in current) current - channelName else current + channelName
        val stored = next.sorted().joinToString("\n")
        runCatching { KV.put(FAVORITES_KEY, stored) }
        update { it.copy(favorites = next) }
    }

    private fun loadFavorites(): Set<String> {
        val raw = runCatching { KV.get(FAVORITES_KEY, "") }.getOrDefault("")
        if (raw.isBlank()) return emptySet()
        return raw.split('\n').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    private companion object {
        const val FAVORITES_KEY = "desktop.live.favorites"
    }
}
