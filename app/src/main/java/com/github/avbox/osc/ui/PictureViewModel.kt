package com.github.avbox.osc.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.avbox.osc.api.ApiConfig
import com.github.avbox.osc.data.AppGraph
import com.github.avbox.osc.data.HistoryWriter
import com.github.avbox.osc.sourcedata.SourceViewModel
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

private const val CHAPTER_FETCH_TIMEOUT_MS = 15_000L
private const val PROGRESS_PREFIX = "pic_pos_"
private const val PROGRESS_SEP = "|"

/** 内置漫画阅读器的状态与章节加载。 */
class PictureViewModel : ViewModel() {

    data class State(
        val title: String = "",
        val chapters: List<PictureChapter> = emptyList(),
        val chapterIndex: Int = 0,
        val images: List<String> = emptyList(),
        val page: Int = 0,
        val loading: Boolean = false,
        val failed: Boolean = false,
        val vertical: Boolean = true,
        /** WebView 模式（插件自带阅读器）：本页让位自动关闭。 */
        val dismiss: Boolean = false,
    ) {
        val chapterName: String get() = chapters.getOrNull(chapterIndex)?.name.orEmpty()
        val hasPrevChapter: Boolean get() = chapterIndex > 0
        val hasNextChapter: Boolean get() = chapterIndex in 0 until chapters.lastIndex
    }

    private val _state = MutableStateFlow(
        State(vertical = KV.get(KVKeys.PICTURE_READER_VERTICAL, true)),
    )
    val state: StateFlow<State> = _state.asStateFlow()

    private var session: PictureSession? = null
    private var loadJob: Job? = null
    private var started = false

    fun start(session: PictureSession) {
        if (started) return
        started = true
        this.session = session
        val index = session.chapterIndex.coerceIn(0, (session.chapters.size - 1).coerceAtLeast(0))
        val saved = readProgress(session)?.takeIf { it.first == index }
        val restorePage = saved?.second ?: 0
        _state.update {
            it.copy(
                title = session.title,
                chapters = session.chapters,
                chapterIndex = index,
                images = session.images,
                page = if (session.images.isEmpty()) 0 else restorePage.coerceIn(0, session.images.lastIndex),
                loading = session.images.isEmpty(),
                failed = false,
            )
        }
        if (session.images.isEmpty()) reload(index, restorePage)
    }

    fun onPageChanged(page: Int) {
        val current = _state.value
        if (current.images.isEmpty()) return
        val target = page.coerceIn(0, current.images.lastIndex)
        if (target == current.page) return
        _state.value = current.copy(page = target)
        saveProgress()
    }

    fun toggleMode() {
        val vertical = !_state.value.vertical
        _state.update { it.copy(vertical = vertical) }
        KV.put(KVKeys.PICTURE_READER_VERTICAL, vertical)
    }

    fun selectChapter(index: Int) {
        val current = _state.value
        if (index !in current.chapters.indices || index == current.chapterIndex) return
        if (current.images.isNotEmpty()) saveProgress()
        _state.update {
            it.copy(chapterIndex = index, images = emptyList(), page = 0, loading = true, failed = false)
        }
        syncHistoryChapter(index)
        reload(index, 0)
    }

    fun previousChapter() = selectChapter(_state.value.chapterIndex - 1)

    fun nextChapter() = selectChapter(_state.value.chapterIndex + 1)

    fun retry() {
        val current = _state.value
        _state.update { it.copy(loading = true, failed = false, images = emptyList(), page = 0) }
        reload(current.chapterIndex, 0)
    }

    fun saveProgress() {
        val session = session ?: return
        val current = _state.value
        if (current.chapters.isEmpty() || current.images.isEmpty()) return
        KV.put(progressKey(session), current.chapterIndex.toString() + PROGRESS_SEP + current.page)
    }

    private fun reload(index: Int, restorePage: Int) {
        val session = session ?: return
        val chapter = session.chapters.getOrNull(index)
        loadJob?.cancel()
        if (chapter == null || chapter.url.isBlank()) {
            _state.update { it.copy(loading = false, failed = true) }
            return
        }
        loadJob = viewModelScope.launch {
            when (val outcome = fetchImages(session, chapter, index)) {
                is FetchOutcome.Images -> {
                    if (_state.value.chapterIndex != index) return@launch
                    val images = outcome.list
                    if (images.isEmpty()) {
                        _state.update { it.copy(loading = false, failed = true, images = emptyList(), page = 0) }
                    } else {
                        _state.update {
                            it.copy(
                                loading = false,
                                failed = false,
                                images = images,
                                page = restorePage.coerceIn(0, images.lastIndex),
                            )
                        }
                        saveProgress()
                    }
                }
                // WebView 模式：插件自带阅读器接管 UI，本页自动关闭让位。
                FetchOutcome.WebviewOwned -> {
                    AppLog.i("echo-pic webview placeholder, reader owns ui")
                    _state.update { it.copy(loading = false, dismiss = true) }
                }
                FetchOutcome.Failed -> {
                    if (_state.value.chapterIndex != index) return@launch
                    AppLog.i("echo-pic fetch-fail idx=$index")
                    _state.update { it.copy(loading = false, failed = true, images = emptyList(), page = 0) }
                }
            }
        }
    }

    private sealed class FetchOutcome {
        data class Images(val list: List<String>) : FetchOutcome()
        object WebviewOwned : FetchOutcome()
        object Failed : FetchOutcome()
    }

    private suspend fun fetchImages(session: PictureSession, chapter: PictureChapter, index: Int): FetchOutcome {
        val progressKey = (session.sourceKey ?: "") + (session.vodId ?: "") + (session.flag ?: "") +
            index + chapter.name
        val subtitleKey = session.sourceKey.toString() + "-" + session.vodId + "-" + session.flag +
            "-" + index + "-" + chapter.name + "-subt"
        val caller = SourceViewModel()
        // 与详情页对齐：spider 自身上限（源配置 timeout，缺省 15s）可能比固定 15s 更长，
        // 不对齐会先于 spider 放弃，慢源永远显示失败。
        val spiderTimeoutMs = (ApiConfig.get().getSource(session.sourceKey)?.playTimeoutSeconds() ?: 15) * 1000L
        val fetchTimeoutMs = maxOf(CHAPTER_FETCH_TIMEOUT_MS, spiderTimeoutMs + 2_000L)
        val result = try {
            withTimeoutOrNull(fetchTimeoutMs) {
                val pending = async { caller.playResult.flow.first { it != null } }
                caller.getPlay(session.sourceKey, session.flag, progressKey, chapter.url, subtitleKey)
                pending.await()
            }
        } finally {
            caller.cancelPlayRequest()
        } ?: return FetchOutcome.Failed
        val images = parsePictures(result)
        if (images != null) return FetchOutcome.Images(images)
        // 没解析出图片但返回了非 pics:// 地址 → 插件在 WebView 里自带阅读器。
        val playUrl = result.optString("playUrl", "")
        val raw = result.opt("url")
        val candidates = if (raw is JSONArray) {
            (0 until raw.length()).map { raw.optString(it, "") }
        } else {
            listOf(raw?.toString().orEmpty())
        }
        val ownsUi = candidates.any { (playUrl + it).isNotBlank() && !(playUrl + it).startsWith("pics://") }
        return if (ownsUi) FetchOutcome.WebviewOwned else FetchOutcome.Failed
    }

    private fun parsePictures(data: JSONObject): List<String>? {
        val playUrl = data.optString("playUrl", "")
        val raw = data.opt("url")
        val candidates = if (raw is JSONArray) {
            (0 until raw.length()).map { raw.optString(it, "") }
        } else {
            listOf(raw?.toString().orEmpty())
        }
        val images = ArrayList<String>()
        for (item in candidates) {
            val full = playUrl + item
            if (!full.startsWith("pics://")) continue
            full.removePrefix("pics://")
                .split("&&")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .forEach(images::add)
        }
        return images.ifEmpty { null }
    }

    private fun readProgress(session: PictureSession): Pair<Int, Int>? {
        // 动态 key 不在 KV 类型注册表里，必须带非空默认值，否则解码器无法判定类型。
        val raw = KV.get(progressKey(session), "")
        if (raw.isEmpty()) return null
        val parts = raw.split(PROGRESS_SEP)
        if (parts.size != 2) return null
        val chapter = parts[0].toIntOrNull() ?: return null
        val page = parts[1].toIntOrNull() ?: return null
        return chapter to page
    }

    private fun progressKey(session: PictureSession): String =
        PROGRESS_PREFIX + (session.sourceKey ?: "") + "_" + (session.vodId ?: "") + "_" + (session.flag ?: "")

    /**
     * 切章后把最新章节写回历史记录：漫画不走播放器，没有 PlaybackStarted 补写，
     * 历史里的 playIndex/playNote 只能在这里跟阅读进度对齐（打开时由 DetailViewModel 写过一次）。
     */
    private fun syncHistoryChapter(index: Int) {
        val session = session ?: return
        val sourceKey = session.sourceKey?.takeIf { it.isNotEmpty() } ?: return
        val vodId = session.vodId?.takeIf { it.isNotEmpty() } ?: return
        val chapterName = session.chapters.getOrNull(index)?.name.orEmpty()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val record = AppGraph.historyRepository.getVodInfo(sourceKey, vodId) ?: return@launch
                if (record.playFlag == session.flag && record.playIndex == index) return@launch
                HistoryWriter.write(
                    sourceKey,
                    record.copy(
                        playFlag = session.flag ?: record.playFlag,
                        playIndex = index,
                        playNote = chapterName,
                    ),
                )
            } catch (t: Throwable) {
                AppLog.e("PictureViewModel", "sync history failed: " + t.message)
            }
        }
    }
}
