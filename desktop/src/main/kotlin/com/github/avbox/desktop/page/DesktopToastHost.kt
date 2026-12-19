package com.github.avbox.desktop.page

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.ui.platform.PlatformToast
import kotlinx.coroutines.delay

/**
 * 桌面端轻提示宿主：轮询 [PlatformToast] 的待显示队列，用自绘 Snackbar 呈现。
 *
 * JVM 侧 `PlatformToast.show()` 只把消息入内存队列并 `println`，必须由壳层消费
 * [PlatformToast.drain] 才能在界面上看到（见 `PlatformToast.kt` 的契约注释）。
 * 挂在主窗口内容最上层即可覆盖所有页面；未装宿主时退化为仅控制台可见。
 */
@Composable
fun DesktopToastHost() {
    val hostState = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        while (true) {
            PlatformToast.drain().forEach { message ->
                hostState.showSnackbar(message = message)
            }
            delay(200)
        }
    }
    Box(Modifier.fillMaxSize()) {
        SnackbarHost(
            hostState = hostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 48.dp),
        )
    }
}
