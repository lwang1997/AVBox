package com.github.avbox.desktop.page

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.github.avbox.desktop.data.DesktopConfigRepository
import com.github.avbox.desktop.data.DesktopSyncConfig
import com.github.avbox.desktop.data.DesktopSyncManager
import com.github.avbox.desktop.data.DesktopSyncSettings
import com.github.avbox.desktop.data.DesktopSyncSettingsState
import com.github.avbox.osc.ui.page.SyncSettingsActions
import com.github.avbox.osc.ui.page.SyncSettingsScreen
import com.github.avbox.osc.ui.platform.PlatformToast
import com.github.avbox.osc.ui.settings.UiSettingsState
import com.github.avbox.osc.util.ApiLineSignal
import kotlinx.coroutines.launch

/** 稳定的 state 容器：给 coroutine 与 remember 闭包共享同一个可变引用，避免捕获旧值。 */
private class DesktopSyncUiState {
    var value by mutableStateOf(DesktopSyncSettingsState.load())
}

/**
 * 桌面端薄壳：收集 State、捕获 dataDir/versionName，把共享的 `SyncSettingsScreen`
 * 当作无状态视图调用。文件名用 Host，避免与 :ui 的同包文件生成同名 JVM 类。
 */
@Composable
fun DesktopSyncSettingsHost(
    repo: DesktopConfigRepository,
    versionName: String,
    onNavigateBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val ui = remember { DesktopSyncUiState() }

    fun refresh() {
        ui.value = DesktopSyncSettingsState.load()
    }

    suspend fun reloadUi() {
        UiSettingsState.reload()
        runCatching { repo.load(useCache = true) }
        ApiLineSignal.notifyChanged()
    }

    fun runAction(block: suspend () -> DesktopSyncManager.Outcome, onSuccess: suspend () -> Unit = {}) {
        if (ui.value.busy) return
        ui.value = ui.value.copy(busy = true)
        scope.launch {
            val outcome = block()
            ui.value = ui.value.copy(busy = false)
            refresh()
            PlatformToast.show(outcome.message)
            if (outcome is DesktopSyncManager.Outcome.Success) onSuccess()
        }
    }

    fun runTest() {
        if (ui.value.busy) return
        ui.value = ui.value.copy(testing = true)
        scope.launch {
            val ok = DesktopSyncManager.testConnection()
            ui.value = ui.value.copy(testing = false)
            PlatformToast.show(if (ok) "连接成功" else "连接失败，请检查地址与账号密码")
        }
    }

    fun runDownloadSettings(onApplied: () -> Unit) {
        if (ui.value.busy) return
        ui.value = ui.value.copy(busy = true)
        scope.launch {
            val outcome = DesktopSyncManager.downloadSettings()
            ui.value = ui.value.copy(busy = false)
            refresh()
            PlatformToast.show(outcome.message)
            if (outcome is DesktopSyncManager.Outcome.Success) {
                reloadUi()
                onApplied()
            }
        }
    }

    val actions = remember(scope, repo, versionName) {
        SyncSettingsActions(
            setUrl = { v -> DesktopSyncConfig.url = v; ui.value = ui.value.copy(url = DesktopSyncConfig.url) },
            setUser = { v -> DesktopSyncConfig.user = v; ui.value = ui.value.copy(user = DesktopSyncConfig.user) },
            setPassword = { v -> DesktopSyncConfig.password = v; ui.value = ui.value.copy(password = DesktopSyncConfig.password) },
            setEncryptPassword = { v ->
                DesktopSyncConfig.encryptPassword = v
                ui.value = ui.value.copy(encryptPassword = DesktopSyncConfig.encryptPassword)
            },
            setAuto = { v -> DesktopSyncConfig.autoEnabled = v; ui.value = ui.value.copy(autoEnabled = v) },
            setItemHistory = { v -> DesktopSyncSettings.history = v; ui.value = ui.value.copy(syncHistory = v) },
            setItemCollect = { v -> DesktopSyncSettings.collect = v; ui.value = ui.value.copy(syncCollect = v) },
            setItemFollow = { v -> DesktopSyncSettings.follow = v; ui.value = ui.value.copy(syncFollow = v) },
            setItemProgress = { v -> DesktopSyncSettings.progress = v; ui.value = ui.value.copy(syncProgress = v) },
            testConnection = { runTest() },
            syncNow = { runAction({ DesktopSyncManager.syncData(repo.dataDir, versionName) }, ::reloadUi) },
            uploadSettings = { runAction({ DesktopSyncManager.uploadSettings() }) },
            downloadSettings = { onApplied -> runDownloadSettings(onApplied) },
            uploadCookies = { runAction({ DesktopSyncManager.uploadCookies() }) },
            downloadCookies = { runAction({ DesktopSyncManager.downloadCookies() }) },
        )
    }

    SyncSettingsScreen(
        onNavigateBack = onNavigateBack,
        state = ui.value.toShared(),
        actions = actions,
    )
}
