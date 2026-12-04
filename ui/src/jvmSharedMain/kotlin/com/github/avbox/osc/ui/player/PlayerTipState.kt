package com.github.avbox.osc.ui.player

/** 播放器中央提示（消息/加载/错误三态）。 */
data class PlayerTipState(
    val msg: String = "",
    val loading: Boolean = false,
    val err: Boolean = false,
)
