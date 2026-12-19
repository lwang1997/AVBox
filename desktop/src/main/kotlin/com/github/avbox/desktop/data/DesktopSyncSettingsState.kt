package com.github.avbox.desktop.data

import com.github.avbox.osc.ui.page.SyncSettingsState

/** 桌面端同步页只读快照：从 KV 加载，供共享 SyncSettingsScreen 消费。 */
data class DesktopSyncSettingsState(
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
) {
    fun toShared(): SyncSettingsState = SyncSettingsState(
        url = url,
        user = user,
        password = password,
        encryptPassword = encryptPassword,
        autoEnabled = autoEnabled,
        syncHistory = syncHistory,
        syncCollect = syncCollect,
        syncFollow = syncFollow,
        syncProgress = syncProgress,
        busy = busy,
        testing = testing,
        lastSyncAt = lastSyncAt,
    )

    companion object {
        fun load(): DesktopSyncSettingsState = DesktopSyncSettingsState(
            url = DesktopSyncConfig.url,
            user = DesktopSyncConfig.user,
            password = DesktopSyncConfig.password,
            encryptPassword = DesktopSyncConfig.encryptPassword,
            autoEnabled = DesktopSyncConfig.autoEnabled,
            syncHistory = DesktopSyncSettings.history,
            syncCollect = DesktopSyncSettings.collect,
            syncFollow = DesktopSyncSettings.follow,
            syncProgress = DesktopSyncSettings.progress,
            lastSyncAt = DesktopSyncConfig.lastSyncAt,
        )
    }
}
