package com.github.avbox.osc.util

import com.github.avbox.shared.core.PlatformEnv
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

// 与 WindowSize.LARGE_SCREEN_MIN_WIDTH_DP 同值，放 util 避免 util→ui 依赖
internal const val TABLET_MIN_WIDTH_DP = 600

internal const val VALUE_LAYOUT_HORIZONTAL = "horizontal"

internal const val VALUE_LAYOUT_VERTICAL = "vertical"

internal fun resolveHomeLayoutVertical(stored: String?, smallestWidthDp: Int): Boolean = when (stored) {
    VALUE_LAYOUT_HORIZONTAL -> false
    VALUE_LAYOUT_VERTICAL -> true
    else -> smallestWidthDp >= TABLET_MIN_WIDTH_DP
}

/**
 * 平台默认首页版式：桌面端直接沿用手机端沉浸式首页（hero + 透明顶栏），
 * 平板/手机仍按最小宽度走原有规则。用户手动选择过版式时 KV 值优先。
 */
internal expect fun platformHomePrefersImmersive(): Boolean

object HomeSettings {

    enum class HomeLayout { Horizontal, Vertical }

    private const val KEY_LAYOUT = "home_layout"

    private val defaultLayout: HomeLayout =
        if (platformHomePrefersImmersive() || !resolveHomeLayoutVertical(null, smallestWidthDp())) {
            HomeLayout.Horizontal
        } else {
            HomeLayout.Vertical
        }

    var layout: HomeLayout
        get() = when (KV.get(KEY_LAYOUT, "")) {
            VALUE_LAYOUT_HORIZONTAL -> HomeLayout.Horizontal
            VALUE_LAYOUT_VERTICAL -> HomeLayout.Vertical
            else -> defaultLayout
        }
        set(value) {
            KV.put(
                KEY_LAYOUT,
                if (value == HomeLayout.Vertical) VALUE_LAYOUT_VERTICAL else VALUE_LAYOUT_HORIZONTAL,
            )
            mutableLayout.value = value
        }

    private val mutableLayout = MutableStateFlow(layout)

    val layoutFlow: StateFlow<HomeLayout> = mutableLayout

    private val mutableContinueWatching = MutableStateFlow(KV.get(KVKeys.HOME_CONTINUE_WATCHING, true))

    val continueWatchingFlow: StateFlow<Boolean> = mutableContinueWatching

    var continueWatchingEnabled: Boolean
        get() = KV.get(KVKeys.HOME_CONTINUE_WATCHING, true)
        set(value) {
            KV.put(KVKeys.HOME_CONTINUE_WATCHING, value)
            mutableContinueWatching.value = value
        }

    private fun smallestWidthDp(): Int = PlatformEnv.smallestWidthDp
}
