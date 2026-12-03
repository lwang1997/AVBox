package com.github.avbox.osc.ui.page

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.avbox.osc.proxy.ProxyController
import com.github.avbox.osc.proxy.ProxyGroup
import com.github.avbox.osc.proxy.ProxyProfile
import com.github.avbox.osc.proxy.ProxyState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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

/**
 * 全量测速结果：group 标明结果属于哪个分组，切分组/换订阅后旧结果自动失效。
 * results 是 node -> 延迟（null = 失败），按完成顺序逐个填充。
 */
data class ProxyDelayState(
    val group: String? = null,
    val testing: Boolean = false,
    val results: Map<String, Int?> = emptyMap(),
)

class ProxySettingsViewModel : ViewModel() {

    private val _ui = MutableStateFlow(ProxyUiState())
    val ui: StateFlow<ProxyUiState> = _ui.asStateFlow()

    private val _delayState = MutableStateFlow(ProxyDelayState())
    val delayState: StateFlow<ProxyDelayState> = _delayState.asStateFlow()

    init {
        _ui.update {
            it.copy(
                webViewSupported = ProxyController.webViewProxySupported(),
                coreAvailable = ProxyController.coreAvailable(),
            )
        }
        viewModelScope.launch {
            combine(
                ProxyController.state,
                ProxyController.settings,
                ProxyController.profiles,
                ProxyController.groups,
                ProxyController.busy,
            ) { state, settings, profiles, groups, busy ->
                val group = settings.group
                    ?: groups.firstOrNull { it.selectable }?.name
                    ?: groups.firstOrNull()?.name
                val current = groups.firstOrNull { it.name == group }
                ProxyUiState(
                    enabled = settings.enabled,
                    domesticDirect = settings.domesticDirect,
                    state = state,
                    profiles = profiles,
                    activeProfileId = settings.activeProfileId,
                    groups = groups,
                    selectedGroup = group,
                    selectedNode = settings.node ?: current?.now,
                    directDomains = settings.directDomains.orEmpty(),
                    directIps = settings.directIps.orEmpty(),
                    busy = busy,
                    webViewSupported = ProxyController.webViewProxySupported(),
                    coreAvailable = ProxyController.coreAvailable(),
                    message = _ui.value.message,
                )
            }.combine(ProxyController.lastError) { ui, error ->
                ui.copy(error = error)
            }.collect { state ->
                _ui.value = state.copy(message = _ui.value.message)
            }
        }
        ProxyController.refreshGroups()
    }

    fun setEnabled(enabled: Boolean) {
        if (!enabled) _delayState.value = ProxyDelayState()
        ProxyController.setEnabled(enabled)
    }

    fun setDomesticDirect(enabled: Boolean) = ProxyController.setDomesticDirect(enabled)

    fun retry() = ProxyController.retry()

    fun selectGroup(name: String) {
        _delayState.value = ProxyDelayState()
        ProxyController.selectGroup(name)
    }

    fun selectNode(group: String, node: String) {
        ProxyController.selectNode(group, node)
    }

    fun addDirectDomain(input: String): Boolean = ProxyController.addDirectDomain(input)

    fun removeDirectDomain(domain: String) = ProxyController.removeDirectDomain(domain)

    fun addDirectIp(input: String): Boolean = ProxyController.addDirectIp(input)

    fun removeDirectIp(ip: String) = ProxyController.removeDirectIp(ip)

    fun setActiveProfile(id: String) {
        _delayState.value = ProxyDelayState()
        ProxyController.setActiveProfile(id)
    }

    fun deleteProfile(id: String) {
        _delayState.value = ProxyDelayState()
        ProxyController.deleteProfile(id)
    }

    fun clearMessage() {
        _ui.update { it.copy(message = null) }
    }

    fun import(name: String, input: String) {
        viewModelScope.launch {
            try {
                val text = input.trim()
                if (text.startsWith("http://", true) || text.startsWith("https://", true)) {
                    ProxyController.importFromUrl(name, text)
                } else {
                    ProxyController.importFromText(name, text)
                }
                _ui.update { it.copy(message = null) }
            } catch (th: Throwable) {
                _ui.update { it.copy(message = th.message ?: th.javaClass.simpleName) }
            }
        }
    }

    /** 编辑订阅：只改名字时不联网；内容变了按导入口径重新解析/拉取。 */
    fun updateProfile(id: String, name: String, input: String) {
        _delayState.value = ProxyDelayState()
        viewModelScope.launch {
            try {
                ProxyController.updateProfile(id, name, input)
            } catch (th: Throwable) {
                _ui.update { it.copy(message = th.message ?: th.javaClass.simpleName) }
            }
        }
    }

    /** 编辑弹层预填：URL 订阅是地址，手动导入的是已存配置文本。 */
    suspend fun profileContent(id: String): String =
        ProxyController.profileContent(id).orEmpty()

    fun refreshProfile(id: String) {
        _delayState.value = ProxyDelayState()
        viewModelScope.launch {
            try {
                ProxyController.refreshProfile(id)
            } catch (th: Throwable) {
                _ui.update { it.copy(message = th.message ?: th.javaClass.simpleName) }
            }
        }
    }

    /** 全量测速当前分组的所有节点；结果按完成顺序逐个推进 state，节点弹层实时刷新。 */
    fun testAllDelays(group: String?) {
        val target = group?.takeIf { it.isNotBlank() } ?: return
        if (_delayState.value.testing) return
        viewModelScope.launch {
            _delayState.value = ProxyDelayState(group = target, testing = true)
            val all = ProxyController.testAllDelays(target) { node, ms ->
                _delayState.update { st ->
                    if (st.group == target && st.testing) {
                        st.copy(results = st.results + (node to ms))
                    } else {
                        st
                    }
                }
            }
            _delayState.update { st ->
                if (st.group == target && st.testing) {
                    st.copy(testing = false, results = all)
                } else {
                    st
                }
            }
        }
    }

    fun logTail(): String = ProxyController.logTail()

    fun exportDiagnostics() {
        viewModelScope.launch {
            val path = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                ProxyController.exportDiagnostics()
            }
            _ui.update { it.copy(message = path ?: "export failed") }
        }
    }

}
