package com.github.avbox.osc.ui.page

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * 手机端源体检入口：把 ViewModel 的状态与动作接到共享面板 [SourceHealthScreen]。
 *
 * 面板本体在 `:ui`（桌面端同款），这里的差异只有「导出文件 / 写剪贴板 / Toast 都要 Context」。
 * ViewModel 用进程级实例（[SourceHealthViewModel.shared]）：页面被回收时体检继续跑，
 * 回到页面进度不丢。
 */
@Composable
fun SourceHealthPanel(
    bottomPadding: Dp,
    vm: SourceHealthViewModel = SourceHealthViewModel.shared,
) {
    val context = LocalContext.current
    val state by vm.state.collectAsStateWithLifecycle()
    SourceHealthScreen(
        state = state,
        actions = remember(vm, context) {
            SourceHealthActions(
                onStart = { vm.start(context) },
                onRetestFailed = { vm.retestFailed(context) },
                onCancel = vm::cancel,
                onExport = { vm.exportReport(context) },
                onCopyFailures = { vm.copyFailures(context) },
            )
        },
        bottomPadding = bottomPadding,
    )
}
