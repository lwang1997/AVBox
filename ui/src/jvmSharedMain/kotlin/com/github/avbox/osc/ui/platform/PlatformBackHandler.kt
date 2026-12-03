package com.github.avbox.osc.ui.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf

/**
 * 返回键分发器：桌面端由窗口壳注册（Esc / 鼠标侧键 / 手势返回），Android 端由
 * `OnBackPressedDispatcher` 注册。栈顶优先，[dispatch] 返回 false 表示无人消费。
 */
class PlatformBackDispatcher {
    private val handlers = ArrayList<() -> Unit>()

    fun push(handler: () -> Unit) {
        handlers.add(handler)
    }

    fun remove(handler: () -> Unit) {
        handlers.remove(handler)
    }

    fun dispatch(): Boolean {
        val handler = handlers.lastOrNull() ?: return false
        handler()
        return true
    }
}

val LocalPlatformBackDispatcher: ProvidableCompositionLocal<PlatformBackDispatcher> =
    compositionLocalOf { error("No PlatformBackDispatcher provided") }

/**
 * 平台无关的返回拦截。
 *
 * Android：`androidx.activity.compose.BackHandler`
 * 桌面：从 [LocalPlatformBackDispatcher] 取栈，DisposableEffect 期间入栈
 */
@Composable
expect fun PlatformBackHandler(enabled: Boolean = true, onBack: () -> Unit)
