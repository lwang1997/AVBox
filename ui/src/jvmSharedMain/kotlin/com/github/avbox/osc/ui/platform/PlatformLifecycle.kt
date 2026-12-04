package com.github.avbox.osc.ui.platform

import androidx.compose.runtime.Composable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner

/**
 * "页面处于前台（STARTED）时执行"的接缝，替代 `repeatOnLifecycle(STARTED)`。
 *
 * Android：随 Activity 生命周期启停；
 * 桌面：窗口存在即视为 STARTED，等价 LaunchedEffect。
 */
@Composable
expect fun PlatformStartedEffect(key: Any?, block: suspend () -> Unit)

/**
 * 分页页面的生命周期门控接缝（对应 androidx `rememberLifecycleOwner(maxLifecycle)`，
 * 该 API 自 lifecycle 2.11 才有，桌面的 KMP 构件停在 2.9.x）。
 *
 * Android：后台页 maxLifecycle 降到 [maxState]，页内 lifecycle-aware 收集
 * （collectAsStateWithLifecycle 等）随之暂停；
 * 桌面：无等价能力（且桌面 tab 极少），透传当前 owner 即可。
 */
@Composable
expect fun PlatformPageLifecycleOwner(maxState: Lifecycle.State): LifecycleOwner
