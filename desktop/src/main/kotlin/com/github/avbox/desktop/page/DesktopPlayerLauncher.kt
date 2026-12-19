package com.github.avbox.desktop.page

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.input.key.KeyEvent
import com.github.avbox.desktop.data.DesktopSourceClient
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.bean.VodInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 播放器快捷键路由。
 *
 * 播放页把自己的按键处理注册进来，由窗口层在 `onPreviewKeyEvent` 里统一分发 ——
 * 不这样挂的话，焦点落在控制条按钮上时空格会被按钮吃掉，Esc 也可能收不到。
 * 每个窗口各持一个实例（独立播放窗口 / 主窗口内嵌播放互不串键）。
 */
internal class PlayerKeyRouter {
    private var owner: Any? = null

    /** 每次重组都会重新注册，保证读到最新的页面状态（返回 true 表示已消费该按键事件）。 */
    private var handler: ((KeyEvent) -> Boolean)? = null

    /** [owner] 用于换集/重建时区分新旧页面，旧页面析构不会清掉新页面的处理器。 */
    fun register(owner: Any, handler: (KeyEvent) -> Boolean) {
        this.owner = owner
        this.handler = handler
    }

    fun unregister(owner: Any) {
        if (this.owner === owner) {
            this.owner = null
            this.handler = null
        }
    }

    fun dispatch(event: KeyEvent): Boolean = handler?.invoke(event) ?: false
}

/** 当前窗口的快捷键路由；没有播放页时为空，退出播放页后自动清空。 */
internal val LocalPlayerKeyRouter = compositionLocalOf<PlayerKeyRouter?> { null }

/**
 * 「上次看到第几集」的本地下标。
 *
 * 不走观看记录（Room）：历史查询带 `cid` 过滤，且网盘源的集名/数量每次解析都可能变；
 * 这里只记一个下标，读写走内存 KV（同步、即时可用），详情页构造快照时直接拿来用。
 */
internal object DesktopLastEpisode {
    private const val PREFIX = "desktop_last_ep"

    private fun key(sourceKey: String?, vodId: String?): String? {
        if (sourceKey.isNullOrEmpty() || vodId.isNullOrEmpty()) return null
        return PREFIX + "|" + sourceKey + "|" + vodId
    }

    fun remember(sourceKey: String?, vodId: String?, index: Int) {
        val k = key(sourceKey, vodId) ?: return
        runCatching { com.github.avbox.osc.util.KV.put(k, index) }
    }

    /** 返回 -1 表示没有记录。 */
    fun get(sourceKey: String?, vodId: String?): Int {
        val k = key(sourceKey, vodId) ?: return -1
        return runCatching { com.github.avbox.osc.util.KV.get(k, -1) }.getOrDefault(-1)
    }
}

/** 详情页点剧集后启动独立播放窗口的参数（url/标题/整季剧集列表/当前集下标/站点上下文）。 */
internal data class PlayerLaunch(
    val url: String,
    val title: String,
    val episodes: List<Pair<String, String>>,
    val index: Int,
    val client: DesktopSourceClient,
    val source: SourceBean,
    val playFlag: String?,
    /** 剧集快照：播放器用它写观看进度 / 换集时刷新观看记录。 */
    val vodInfo: VodInfo? = null,
    /** 本地文件播放：url 即文件路径，跳过站点解析与弹幕。 */
    val localFile: Boolean = false,
    /** 直播直链：url 已是可播放流，headers 由频道携带，跳过站点解析与弹幕。 */
    val live: Boolean = false,
    val liveHeaders: Map<String, String> = emptyMap(),
    /** 音乐模式：启动即进入音频/歌词界面。 */
    val music: Boolean = false,
    /** true = 在主窗口内播放；false = 单独播放窗口。 */
    val inline: Boolean = false,
    /** 自动切线路时已经尝试过的线路，避免在同一集上反复来回切。 */
    val triedLineFlags: List<String> = emptyList(),
)

/** 桌面端「详情页播放」模式：新窗口 / 当前界面。 */
internal object DesktopPlayMode {
    private const val KEY = "desktop_detail_play_inline"

    val inline: Boolean
        get() = runCatching { com.github.avbox.osc.util.KV.get(KEY, false) }.getOrDefault(false)

    fun setInline(value: Boolean) {
        runCatching { com.github.avbox.osc.util.KV.put(KEY, value) }
    }
}

/**
 * 独立播放窗口的会话槽。
 *
 * 页面只负责 [open]，窗口的创建/销毁由 Main 的组合根负责；关闭窗口即 [close]。
 * 状态用 StateFlow 暴露，避免页面跨对象直写可变状态。
 */
internal object DesktopPlayerLauncher {

    private val _session = MutableStateFlow<PlayerLaunch?>(null)

    val session: StateFlow<PlayerLaunch?> = _session.asStateFlow()

    fun open(launch: PlayerLaunch) {
        // 正在换集/换源时沿用当前会话模式，避免中途把播放器从内嵌弹到新窗口
        val inline = _session.value?.inline ?: DesktopPlayMode.inline
        _session.value = launch.copy(inline = inline)
    }

    fun close() {
        _session.value = null
    }
}
