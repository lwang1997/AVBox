package com.github.avbox.osc.ui.platform

import androidx.compose.ui.Modifier

/**
 * 卡片上的副键（鼠标右键）点击。
 *
 * 手机端没有副键，actual 为 no-op，仍由长按弹菜单；
 * 桌面端把右键映射为一次「长按」，用于弹出收藏 / 搜索相似菜单。
 */
expect fun Modifier.onSecondaryClick(action: () -> Unit): Modifier
