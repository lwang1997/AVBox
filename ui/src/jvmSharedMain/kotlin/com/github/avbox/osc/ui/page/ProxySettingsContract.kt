package com.github.avbox.osc.ui.page

import com.github.avbox.osc.proxy.ProxyGroup
import com.github.avbox.osc.proxy.ProxyProfile
import com.github.avbox.osc.proxy.ProxyState

/**
 * 代理设置页的跨模块展示契约。
 *
 * ProxyUiState / ProxyDelayState 原在 app 侧 ProxySettingsViewModel，
 * 下沉到 :ui 后 ProxySettingsPage 才能成为无状态 Composable；VM 同包引用即可。
 */
data class ProxyUiState(
    val enabled: Boolean = false,
    val domesticDirect: Boolean = true,
    val state: ProxyState = ProxyState.Disabled,
    val profiles: List<ProxyProfile> = emptyList(),
    val activeProfileId: String? = null,
    val groups: List<ProxyGroup> = emptyList(),
    val selectedGroup: String? = null,
    val selectedNode: String? = null,
    val directDomains: List<String> = emptyList(),
    val directIps: List<String> = emptyList(),
    val proxyDomains: List<String> = emptyList(),
    val proxyIps: List<String> = emptyList(),
    val autoUpdateHours: Int = 0,
    val busy: Boolean = false,
    val error: String? = null,
    val webViewSupported: Boolean = true,
    val coreAvailable: Boolean = true,
    val message: String? = null,
) {
    val currentGroup: ProxyGroup?
        get() = groups.firstOrNull { it.name == selectedGroup }
            ?: groups.firstOrNull { it.selectable }
            ?: groups.firstOrNull()

    val currentProfile: ProxyProfile?
        get() = profiles.firstOrNull { it.id == activeProfileId }
}

/** 全量测速结果：group 标明结果属于哪个分组，切分组/换订阅后旧结果自动失效。 */
data class ProxyDelayState(
    val group: String? = null,
    val testing: Boolean = false,
    val results: Map<String, Int?> = emptyMap(),
)

/** ProxySettingsPage 的动作回调。 */
data class ProxySettingsActions(
    val onSetEnabled: (Boolean) -> Unit,
    val onSetDomesticDirect: (Boolean) -> Unit,
    val onRetry: () -> Unit,
    val onGetLogTail: () -> String,
    val onClearMessage: () -> Unit,
    val onTestAllDelays: (String?) -> Unit,
    val onExportDiagnostics: () -> Unit,
    val onImport: (String, String) -> Unit,
    val onSelectProfile: (String) -> Unit,
    val onRefreshProfile: (String) -> Unit,
    val onUpdateProfile: (String, String, String) -> Unit,
    val onDeleteProfile: (String) -> Unit,
    val onSelectGroup: (String) -> Unit,
    val onSelectNode: (String, String) -> Unit,
    val onAddDirectDomain: (String) -> Boolean,
    val onRemoveDirectDomain: (String) -> Unit,
    val onAddDirectIp: (String) -> Boolean,
    val onRemoveDirectIp: (String) -> Unit,
    val onAddProxyDomain: (String) -> Boolean,
    val onRemoveProxyDomain: (String) -> Unit,
    val onAddProxyIp: (String) -> Boolean,
    val onRemoveProxyIp: (String) -> Unit,
    val onSetAutoUpdateHours: (Int) -> Unit,
)
