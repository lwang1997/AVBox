package com.github.avbox.osc.ui.page

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel

/**
 * Android 薄壳：收集 ViewModel 的 State、捕获 Context（Toast / 网络校验），
 * 把共享的 `SyncSettingsScreen` 当作无状态视图调用。
 *
 * 文件名用 `SyncSettingsHost` 而非 `SyncSettingsPage`，避免与 :ui 的同包文件
 * 生成同名 JVM 类（`SyncSettingsPageKt`）导致 dex 合并丢方法。
 */
@Composable
fun SyncSettingsScreen(
    onNavigateBack: () -> Unit,
    vm: SyncSettingsViewModel = viewModel(),
) {
    val context = LocalContext.current
    val state by vm.state
    val actions = remember(context, vm) {
        SyncSettingsActions(
            setUrl = vm::setUrl,
            setUser = vm::setUser,
            setPassword = vm::setPassword,
            setEncryptPassword = vm::setEncryptPassword,
            setAuto = vm::setAuto,
            setItemHistory = vm::setItemHistory,
            setItemCollect = vm::setItemCollect,
            setItemFollow = vm::setItemFollow,
            setItemProgress = vm::setItemProgress,
            testConnection = { vm.testConnection(context) },
            syncNow = { vm.syncNow(context) },
            uploadSettings = { vm.uploadSettings(context) },
            downloadSettings = { onApplied -> vm.downloadSettings(context, onApplied) },
            uploadCookies = { vm.uploadCookies(context) },
            downloadCookies = { vm.downloadCookies(context) },
        )
    }
    SyncSettingsScreen(
        onNavigateBack = onNavigateBack,
        state = state,
        actions = actions,
    )
}
