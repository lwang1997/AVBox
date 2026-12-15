package com.github.avbox.osc.ui.page

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

/**
 * ProxySettingsPage 的 app 薄壳：collect ProxySettingsViewModel 的 flow，
 * 组装成 :ui 的纯展示契约。文件名与 :ui 侧不同（Host vs Page），避免同包同名 JVM 类冲突。
 */
@Composable
fun ProxySettingsHost(
    onNavigateBack: () -> Unit,
    vm: ProxySettingsViewModel = viewModel(),
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val delay by vm.delayState.collectAsStateWithLifecycle()

    ProxySettingsScreen(
        ui = ui,
        delay = delay,
        actions = ProxySettingsActions(
            onSetEnabled = vm::setEnabled,
            onSetDomesticDirect = vm::setDomesticDirect,
            onRetry = vm::retry,
            onGetLogTail = vm::logTail,
            onClearMessage = vm::clearMessage,
            onTestAllDelays = vm::testAllDelays,
            onExportDiagnostics = vm::exportDiagnostics,
            onImport = vm::import,
            onSelectProfile = vm::setActiveProfile,
            onRefreshProfile = vm::refreshProfile,
            onUpdateProfile = vm::updateProfile,
            onDeleteProfile = vm::deleteProfile,
            onSelectGroup = vm::selectGroup,
            onSelectNode = vm::selectNode,
            onAddDirectDomain = vm::addDirectDomain,
            onRemoveDirectDomain = vm::removeDirectDomain,
            onAddDirectIp = vm::addDirectIp,
            onRemoveDirectIp = vm::removeDirectIp,
            onAddProxyDomain = vm::addProxyDomain,
            onRemoveProxyDomain = vm::removeProxyDomain,
            onAddProxyIp = vm::addProxyIp,
            onRemoveProxyIp = vm::removeProxyIp,
            onSetAutoUpdateHours = vm::setAutoUpdateHours,
        ),
        onNavigateBack = onNavigateBack,
        onLoadProfileContent = { id -> vm.profileContent(id) },
    )
}
