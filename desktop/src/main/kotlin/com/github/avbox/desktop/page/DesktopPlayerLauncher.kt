package com.github.avbox.desktop.page

import com.github.avbox.desktop.data.DesktopSourceClient
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.bean.VodInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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
)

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
        _session.value = launch
    }

    fun close() {
        _session.value = null
    }
}
