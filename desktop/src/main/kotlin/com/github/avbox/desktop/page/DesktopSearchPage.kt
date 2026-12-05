package com.github.avbox.desktop.page

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.avbox.desktop.data.DesktopSourceClient
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.net.SearchSettings
import com.github.avbox.osc.ui.LayoutSwitchAction
import com.github.avbox.osc.ui.RailResults
import com.github.avbox.osc.ui.SearchHits
import com.github.avbox.osc.ui.SearchIdleContent
import com.github.avbox.osc.ui.SearchListResults
import com.github.avbox.osc.ui.SearchResultState
import com.github.avbox.osc.ui.SearchSourceResult
import com.github.avbox.osc.ui.WindowSize
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.components.LoadState
import com.github.avbox.osc.ui.components.LoadStateBox
import com.github.avbox.osc.ui.components.SearchField
import com.github.avbox.osc.ui.components.TopBarActionBox
import com.github.avbox.osc.ui.components.VodCard
import com.github.avbox.osc.ui.components.cardAspectRatio
import com.github.avbox.osc.ui.components.cardLayout
import com.github.avbox.osc.ui.platform.PlatformBackHandler
import com.github.avbox.osc.util.HistoryHelper
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.osc.util.SearchSettingsState
import com.github.avbox.osc.util.SearchVariants
import com.github.avbox.osc.util.UserAgentPool
import com.github.avbox.osc.util.net.Http
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.common_back
import com.github.avbox.ui.resources.ic_arrow_left
import com.github.avbox.ui.resources.search_no_exact_result
import com.github.avbox.ui.resources.search_no_result
import com.github.avbox.ui.resources.search_no_site
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.stringResource
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

private const val SEARCH_TIMEOUT_MS = 15_000L
private const val SEARCH_VARIANT_TIMEOUT_MS = 10_000L
private const val DOUBAN_HOT_URL =
    "https://movie.douban.com/j/new_search_subjects?sort=U&range=0,10&tags=&playable=1&start=0&year_range="
private const val DOUBAN_REFERER = "https://movie.douban.com/"
private const val HOT_SEARCH_LIMIT = 20

/**
 * 桌面搜索页的数据层：与手机端同一套「多源并发搜索」语义。
 *
 * 结果按站点聚合成 [SearchSourceResult]，命中一个站点就推一次，UI 无需等最慢的站点。
 */
class DesktopSearchController(
    private val client: DesktopSourceClient,
    private val scope: CoroutineScope,
    private val sourcesProvider: () -> List<SourceBean>,
    private val pickedProvider: () -> Set<String>,
) {

    var results: List<SearchSourceResult> by mutableStateOf(emptyList())
        private set
    var running: Boolean by mutableStateOf(false)
        private set
    var searchedTitle: String by mutableStateOf("")
        private set
    var exactMatch: Boolean by mutableStateOf(false)
        private set
    var sitesEmpty: Boolean by mutableStateOf(false)
        private set
    /** 是否已经发起过搜索：用于区分「起始页（历史/热搜）」与「搜索完成但 0 条结果」。 */
    var searched: Boolean by mutableStateOf(false)
        private set
    var history: List<String> by mutableStateOf(emptyList())
        private set
    var hotSearch: List<String> by mutableStateOf(emptyList())
        private set

    private var token = 0
    private var job: Job? = null

    init {
        history = KV.get(KVKeys.SEARCH_HISTORY, ArrayList<String>())
        fetchHotSearch()
    }

    fun search(title: String) {
        val query = title.trim()
        if (query.isEmpty()) return
        val myToken = ++token
        job?.cancel()
        searched = true
        searchedTitle = query
        exactMatch = SearchSettingsState.exactMatch
        HistoryHelper.setSearchHistory(query)
        history = KV.get(KVKeys.SEARCH_HISTORY, ArrayList<String>())

        val picked = pickedProvider()
        val sites = sourcesProvider()
            .filter { it.key.orEmpty() in picked && it.isSearchable() && client.supports(it) }
        sitesEmpty = sites.isEmpty()
        results = emptyList()
        if (sites.isEmpty()) {
            running = false
            return
        }
        running = true

        val attempts = if (exactMatch) {
            listOf(query)
        } else {
            (listOf(query) + SearchVariants.variants(query)).distinct()
        }
        val semaphore = Semaphore(SearchSettingsState.searchThreads.coerceIn(1, 32))
        val merged = Collections.synchronizedList(ArrayList<SearchSourceResult>())
        val arrivals = AtomicInteger(0)
        job = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    coroutineScope {
                        sites.map { site ->
                            async {
                                semaphore.withPermit {
                                    try {
                                        if (myToken != token) return@withPermit
                                        val key = site.key.orEmpty()
                                        for ((index, attempt) in attempts.withIndex()) {
                                            if (myToken != token) return@withPermit
                                            val budget = if (index == 0) SEARCH_TIMEOUT_MS else SEARCH_VARIANT_TIMEOUT_MS
                                            val outcome = withTimeoutOrNull(budget) { client.search(site, attempt) }
                                            val videos = when (outcome) {
                                                is DesktopSourceClient.Outcome.Ok ->
                                                    outcome.value?.movie?.videoList.orEmpty()
                                                else -> emptyList()
                                            }.filter { !exactMatch || SearchSettings.isExactMatch(it.name, attempt) }
                                            if (videos.isEmpty()) continue
                                            videos.forEach { it.sourceKey = key }
                                            val row = SearchSourceResult(
                                                sourceKey = key,
                                                sourceName = site.name.orEmpty().ifBlank { key },
                                                state = SearchResultState.Done,
                                                videos = videos,
                                                arrivedAt = arrivals.incrementAndGet(),
                                                matchedTitle = attempt.takeIf { it != query },
                                            )
                                            merged.add(row)
                                            withContext(Dispatchers.Main) {
                                                if (myToken == token) {
                                                    val snapshot = synchronized(merged) { merged.toList() }
                                                    results = snapshot
                                                }
                                            }
                                            return@withPermit
                                        }
                                    } catch (t: CancellationException) {
                                        throw t
                                    } catch (_: Throwable) {
                                    }
                                }
                            }
                        }.awaitAll()
                    }
                }
            } finally {
                if (myToken == token) running = false
            }
        }
    }

    fun cancel() {
        token++
        job?.cancel()
        running = false
    }

    fun clearHistory() {
        HistoryHelper.clearSearchHistory()
        history = emptyList()
    }

    fun removeHistory(word: String) {
        HistoryHelper.removeSearchHistory(word)
        history = KV.get(KVKeys.SEARCH_HISTORY, ArrayList<String>())
    }

    private fun fetchHotSearch() {
        scope.launch(Dispatchers.IO) {
            val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA)
                .format(java.util.Date())
            val cached = KV.get(KVKeys.HOME_HOT, "")
            if (KV.get(KVKeys.HOME_HOT_DAY, "") == today && cached.isNotEmpty()) {
                val titles = parseHotTitles(cached)
                if (titles.isNotEmpty()) {
                    hotSearch = titles
                    return@launch
                }
            }
            val year = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
            try {
                val body = Http.get(DOUBAN_HOT_URL + year + "," + year) {
                    headers("User-Agent", UserAgentPool.random())
                    headers("Referer", DOUBAN_REFERER)
                }
                val titles = parseHotTitles(body)
                if (titles.isNotEmpty()) {
                    KV.put(KVKeys.HOME_HOT, body)
                    KV.put(KVKeys.HOME_HOT_DAY, today)
                }
                hotSearch = titles
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                hotSearch = parseHotTitles(KV.get(KVKeys.HOME_HOT, ""))
            }
        }
    }

    private fun parseHotTitles(json: String): List<String> = try {
        val array = org.json.JSONObject(json).optJSONArray("data") ?: return emptyList()
        (0 until minOf(array.length(), HOT_SEARCH_LIMIT))
            .mapNotNull { array.optJSONObject(it)?.optString("title")?.takeIf { t -> t.isNotEmpty() } }
    } catch (_: Throwable) {
        emptyList()
    }
}

/** 独立搜索页：搜索历史/热搜 → 多源结果（左侧来源栏 + 卡片/列表两种版式）。 */
@Composable
fun DesktopSearchPage(
    controller: DesktopSearchController,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
    onCardClick: (Movie.Video) -> Unit,
    onOpenPartition: (List<Movie.Video>, String) -> Unit,
) {
    PlatformBackHandler(enabled = true) { onBack() }
    val focusManager = LocalFocusManager.current
    var query by remember { mutableStateOf(controller.searchedTitle) }
    var selectedSource by remember { mutableStateOf<String?>(null) }
    var resultLayout by remember { mutableStateOf(SearchSettingsState.resultLayout) }
    val listState = rememberLazyListState()
    val railState = rememberLazyListState()
    val railResultState = rememberLazyListState()

    LaunchedEffect(resultLayout) { selectedSource = null }

    fun submit(text: String) {
        val value = text.trim()
        if (value.isEmpty()) return
        query = value
        selectedSource = null
        controller.search(value)
    }

    AppTopBarScaffold(
        collapseEnabled = false,
        topBarStartInset = contentPadding.calculateStartPadding(LocalLayoutDirection.current),
        navigationIcon = {
            TopBarActionBox(
                iconRes = Res.drawable.ic_arrow_left,
                contentDescription = stringResource(Res.string.common_back),
                onClick = onBack,
            )
        },
        titleContent = {
            SearchField(
                query = query,
                onQueryChange = { query = it },
                onSearch = { submit(query) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp),
                trailing = {
                    LayoutSwitchAction(
                        selected = resultLayout,
                        onSelect = {
                            resultLayout = it
                            SearchSettingsState.resultLayout = it
                        },
                    )
                },
            )
        },
    ) { topPad, _ ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(onTap = { focusManager.clearFocus() })
                },
        ) {
            val results = controller.results
            val running = controller.running
            when {
                !controller.searched ->
                    SearchIdleContent(
                        history = controller.history,
                        hotSearch = controller.hotSearch,
                        suggest = emptyList(),
                        query = query,
                        topPad = topPad,
                        onSearch = { submit(it) },
                        onClearHistory = { controller.clearHistory() },
                        onRemoveHistory = { controller.removeHistory(it) },
                    )
                results.isEmpty() && !running && controller.sitesEmpty ->
                    SearchEmptyBox(topPad, stringResource(Res.string.search_no_site))
                else -> SearchResultsArea(
                    results = results,
                    running = running,
                    selectedSource = selectedSource,
                    onSelectSource = { selectedSource = it },
                    searchedTitle = controller.searchedTitle,
                    exactMatch = controller.exactMatch,
                    topPad = topPad,
                    resultLayout = resultLayout,
                    railState = railState,
                    railResultState = railResultState,
                    listState = listState,
                    onCardClick = onCardClick,
                    onOpenPartition = onOpenPartition,
                )
            }
        }
    }
}

@Composable
private fun SearchResultsArea(
    results: List<SearchSourceResult>,
    running: Boolean,
    selectedSource: String?,
    onSelectSource: (String?) -> Unit,
    searchedTitle: String,
    exactMatch: Boolean,
    topPad: Dp,
    resultLayout: SearchSettingsState.SearchLayout,
    railState: LazyListState,
    railResultState: LazyListState,
    listState: LazyListState,
    onCardClick: (Movie.Video) -> Unit,
    onOpenPartition: (List<Movie.Video>, String) -> Unit,
) {
    val hits = SearchHits.sources(results)
    if (hits.isEmpty() && !running) {
        SearchEmptyBox(
            topPad = topPad,
            text = if (exactMatch) {
                stringResource(Res.string.search_no_exact_result, searchedTitle)
            } else {
                stringResource(Res.string.search_no_result, searchedTitle)
            },
        )
        return
    }
    AnimatedContent(
        targetState = resultLayout,
        label = "desktopSearchResultLayout",
    ) { layout ->
        if (layout == SearchSettingsState.SearchLayout.Vertical) {
            RailResults(
                hits = hits,
                running = running,
                selectedSource = selectedSource,
                onSelectSource = onSelectSource,
                topPad = topPad,
                railState = railState,
                listState = railResultState,
                onCardClick = onCardClick,
                onCardLongClick = {},
                onLoadMore = {},
                searchedTitle = searchedTitle,
            )
        } else {
            SearchListResults(
                done = hits,
                running = running,
                selectedSource = selectedSource,
                onSelectSource = onSelectSource,
                listState = listState,
                topPad = topPad,
                onCardClick = onCardClick,
                onCardLongClick = {},
                onLoadMore = {},
                onOpenPartition = onOpenPartition,
            )
        }
    }
}

/**
 * 搜索结果的「全部」页：把某个来源的命中结果铺成网格。
 *
 * 对应手机端 `PartitionListActivity` 的 `MODE_SEARCH`（同样是标题 + 返回 + 网格）。
 */
@Composable
fun DesktopSearchPartitionPage(
    videos: List<Movie.Video>,
    title: String,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
    onCardClick: (Movie.Video) -> Unit,
) {
    PlatformBackHandler(enabled = true) { onBack() }
    AppTopBarScaffold(
        collapseEnabled = false,
        topBarStartInset = contentPadding.calculateStartPadding(LocalLayoutDirection.current),
        navigationIcon = {
            TopBarActionBox(
                iconRes = Res.drawable.ic_arrow_left,
                contentDescription = stringResource(Res.string.common_back),
                onClick = onBack,
            )
        },
        titleContent = {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
    ) { topPad, _ ->
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val style = videos.firstOrNull()?.style
            val columns = WindowSize.gridColumns(
                availableWidthDp = (maxWidth - 32.dp).value.toInt(),
                minColumns = 3,
                style = style,
                folderList = false,
            )
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = topPad + 8.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                itemsIndexed(videos, key = { index, video -> "${index}_${video.id}_${video.name}" }) { _, video ->
                    VodCard(
                        video = video,
                        onClick = { onCardClick(video) },
                        onLongClick = {},
                        style = style.cardLayout(),
                        aspectRatio = style.cardAspectRatio(),
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchEmptyBox(topPad: Dp, text: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        LoadStateBox(
            state = LoadState.Empty,
            emptyText = text,
            errorText = "",
            retryText = "",
            modifier = Modifier
                .fillMaxSize()
                .padding(top = topPad),
        )
    }
}
