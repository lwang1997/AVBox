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
