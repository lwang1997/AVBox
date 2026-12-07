package com.github.avbox.osc.ui.page

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 同步设置页的只读快照。网络 token / Toast / Context 都属于平台侧，不进这里。 */
data class SyncSettingsState(
    val url: String = "",
    val user: String = "",
    val password: String = "",
    val encryptPassword: String = "",
    val autoEnabled: Boolean = false,
    val syncHistory: Boolean = true,
    val syncCollect: Boolean = true,
    val syncFollow: Boolean = true,
    val syncProgress: Boolean = true,
    val busy: Boolean = false,
    val testing: Boolean = false,
    val lastSyncAt: Long = 0L,
)

/**
 * 同步页交互回调。Context（Toast / 网络配置校验）由平台侧在闭包里捕获，
 * 共享页只负责把事件抛回来。
 */
data class SyncSettingsActions(
    val setUrl: (String) -> Unit,
    val setUser: (String) -> Unit,
    val setPassword: (String) -> Unit,
    val setEncryptPassword: (String) -> Unit,
    val setAuto: (Boolean) -> Unit,
    val setItemHistory: (Boolean) -> Unit,
    val setItemCollect: (Boolean) -> Unit,
    val setItemFollow: (Boolean) -> Unit,
    val setItemProgress: (Boolean) -> Unit,
    val testConnection: () -> Unit,
    val syncNow: () -> Unit,
    val uploadSettings: () -> Unit,
    val downloadSettings: (onApplied: () -> Unit) -> Unit,
    val uploadCookies: () -> Unit,
    val downloadCookies: () -> Unit,
)

/** 展示用：上次同步时间。无记录时页面侧显示 "从未"。 */
fun formatSyncTime(ms: Long): String {
    val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
    return fmt.format(Date(ms))
}
