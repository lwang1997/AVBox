package com.github.avbox.osc.ui.platform

import androidx.compose.runtime.Composable

/**
 * "页面处于前台（STARTED）时执行"的接缝，替代 `repeatOnLifecycle(STARTED)`。
 *
 * Android：随 Activity 生命周期启停；
 * 桌面：窗口存在即视为 STARTED，等价 LaunchedEffect。
 */
@Composable
expect fun PlatformStartedEffect(key: Any?, block: suspend () -> Unit)
