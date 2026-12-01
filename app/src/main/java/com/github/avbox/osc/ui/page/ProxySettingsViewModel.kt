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

class ProxySettingsViewModel : ViewModel() {

    private val _ui = MutableStateFlow(ProxyUiState())
    val ui: StateFlow<ProxyUiState> = _ui.asStateFlow()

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

    fun setEnabled(enabled: Boolean) = ProxyController.setEnabled(enabled)

    fun setDomesticDirect(enabled: Boolean) = ProxyController.setDomesticDirect(enabled)

    fun retry() = ProxyController.retry()

    fun selectGroup(name: String) = ProxyController.selectGroup(name)

    fun selectNode(group: String, node: String) = ProxyController.selectNode(group, node)

    fun addDirectDomain(input: String): Boolean = ProxyController.addDirectDomain(input)

    fun removeDirectDomain(domain: String) = ProxyController.removeDirectDomain(domain)

    fun setActiveProfile(id: String) = ProxyController.setActiveProfile(id)

    fun deleteProfile(id: String) = ProxyController.deleteProfile(id)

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

    fun refreshProfile(id: String) {
        viewModelScope.launch {
            try {
                ProxyController.refreshProfile(id)
            } catch (th: Throwable) {
                _ui.update { it.copy(message = th.message ?: th.javaClass.simpleName) }
            }
        }
    }

    fun testDelay(node: String?) {
        val target = node?.takeIf { it.isNotBlank() } ?: return
        viewModelScope.launch {
            val delay = ProxyController.testDelay(target)
            _ui.update {
                it.copy(message = if (delay != null) "$delay ms" else "delay failed")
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
