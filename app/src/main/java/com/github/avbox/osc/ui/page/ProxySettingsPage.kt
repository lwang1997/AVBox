@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.github.avbox.osc.ui.page

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.github.avbox.osc.R
import com.github.avbox.osc.proxy.ProxyController
import com.github.avbox.osc.proxy.ProxyProfile
import com.github.avbox.osc.proxy.ProxyState
import com.github.avbox.osc.ui.components.AVBoxAlertDialog
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.components.SettingsCard
import com.github.avbox.osc.ui.components.SettingsCardPosition
import com.github.avbox.osc.ui.components.SettingsGroup
import com.github.avbox.osc.ui.components.SettingsIconBadge
import com.github.avbox.osc.ui.components.SettingsRow
import com.github.avbox.osc.ui.components.SettingsSwitchRow
import com.github.avbox.osc.ui.components.TopBarActionBox
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ProxySettingsScreen(
    onNavigateBack: () -> Unit,
    vm: ProxySettingsViewModel = viewModel(),
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showAdd by remember { mutableStateOf(false) }
    var actionsProfile by remember { mutableStateOf<ProxyProfile?>(null) }
    var deleteTarget by remember { mutableStateOf<ProxyProfile?>(null) }
    var showGroups by remember { mutableStateOf(false) }
    var showNodes by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    var showDirectAdd by remember { mutableStateOf(false) }
    var directInput by remember { mutableStateOf("") }
    var directDelete by remember { mutableStateOf<String?>(null) }
    var addInput by remember { mutableStateOf("") }
    var addName by remember { mutableStateOf("") }

    LaunchedEffect(ui.message) {
        val message = ui.message ?: return@LaunchedEffect
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        vm.clearMessage()
    }

    AppTopBarScaffold(
        titleContent = {
            Text(
                text = stringResource(R.string.settings_proxy_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        navigationIcon = {
            TopBarActionBox(
                R.drawable.ic_arrow_left,
                stringResource(R.string.common_back),
                onClick = onNavigateBack,
            )
        },
    ) { topPad, _ ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 8.dp),
        ) {
            Spacer(Modifier.height(topPad + 8.dp))

            ProxyStatusCard(ui = ui, onToggle = vm::setEnabled, onRetry = vm::retry)

            Spacer(Modifier.height(12.dp))

            SettingsGroup(title = null) {
                SettingsCard(SettingsCardPosition.SINGLE) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.proxy_domestic_title),
                        subtitle = stringResource(
                            if (ui.domesticDirect) R.string.proxy_domestic_subtitle
                            else R.string.proxy_domestic_subtitle_off,
                        ),
                        checked = ui.domesticDirect,
                        leadingIconRes = R.drawable.ic_settings_doh,
                        onCheckedChange = vm::setDomesticDirect,
                    )
                }
            }

            Spacer(Modifier.height(24.dp))

            SettingsGroup(title = stringResource(R.string.proxy_subscription_title)) {
                if (ui.profiles.isEmpty()) {
                    SettingsCard(SettingsCardPosition.SINGLE) {
                        SettingsRow(
                            title = stringResource(R.string.proxy_add),
                            subtitle = stringResource(R.string.proxy_empty),
                            iconRes = R.drawable.ic_settings_proxy,
                            onClick = {
                                addInput = ""
                                addName = ""
                                showAdd = true
                            },
                        )
                    }
                } else {
                    val total = ui.profiles.size + 1
                    ui.profiles.forEachIndexed { index, profile ->
                        SettingsCard(cardPosition(index, total)) {
                            SettingsRow(
                                title = profile.name,
                                subtitle = profileSubtitle(profile),
                                valueText = if (profile.id == ui.activeProfileId) {
                                    stringResource(R.string.proxy_current)
                                } else {
                                    null
                                },
                                onClick = { actionsProfile = profile },
                            )
                        }
                    }
                    SettingsCard(cardPosition(ui.profiles.size, total)) {
                        SettingsRow(
                            title = stringResource(R.string.proxy_add),
                            iconRes = R.drawable.ic_settings_proxy,
                            onClick = {
                                addInput = ""
                                addName = ""
                                showAdd = true
                            },
                        )
                    }
                }
            }

            Spacer(Modifier.height(28.dp))

            SettingsGroup(title = stringResource(R.string.proxy_node_section_title)) {
                val group = ui.currentGroup
                val canPickNode = group != null && group.selectable && group.nodes.isNotEmpty()
                SettingsCard(SettingsCardPosition.FIRST) {
                    SettingsRow(
                        title = stringResource(R.string.proxy_group_title),
                        valueText = ui.selectedGroup ?: stringResource(R.string.proxy_group_empty),
                        enabled = ui.groups.isNotEmpty(),
                        onClick = { showGroups = true },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsRow(
                        title = stringResource(R.string.proxy_node_title),
                        valueText = ui.selectedNode ?: stringResource(R.string.proxy_node_auto),
                        enabled = canPickNode,
                        onClick = { showNodes = true },
                    )
                }
                SettingsCard(SettingsCardPosition.LAST) {
                    SettingsRow(
                        title = stringResource(R.string.proxy_delay_test),
                        enabled = ui.state is ProxyState.Running,
                        onClick = { vm.testDelay(ui.selectedNode ?: ui.currentGroup?.now) },
                    )
                }
            }

            Spacer(Modifier.height(28.dp))

            SettingsGroup(title = stringResource(R.string.proxy_direct_title)) {
                if (ui.directDomains.isEmpty()) {
                    SettingsCard(SettingsCardPosition.SINGLE) {
                        SettingsRow(
                            title = stringResource(R.string.proxy_direct_add),
                            subtitle = stringResource(R.string.proxy_direct_empty),
                            iconRes = R.drawable.ic_settings_proxy,
                            onClick = {
                                directInput = ""
                                showDirectAdd = true
                            },
                        )
                    }
                } else {
                    val total = ui.directDomains.size + 1
                    ui.directDomains.forEachIndexed { index, domain ->
                        SettingsCard(cardPosition(index, total)) {
                            SettingsRow(
                                title = domain,
                                subtitle = stringResource(R.string.proxy_direct_row_subtitle),
                                onClick = { directDelete = domain },
                            )
                        }
                    }
                    SettingsCard(cardPosition(ui.directDomains.size, total)) {
                        SettingsRow(
                            title = stringResource(R.string.proxy_direct_add),
                            iconRes = R.drawable.ic_settings_proxy,
                            onClick = {
                                directInput = ""
                                showDirectAdd = true
                            },
                        )
                    }
                }
            }

            Spacer(Modifier.height(28.dp))

            SettingsGroup(title = stringResource(R.string.proxy_diag_title)) {
                val warning = !ui.webViewSupported
                val total = 3 + if (warning) 1 else 0
                var index = 0
                if (warning) {
                    SettingsCard(cardPosition(index++, total)) {
                        SettingsRow(
                            title = stringResource(R.string.proxy_webview_unsupported),
                            enabled = false,
                        )
                    }
                }
                SettingsCard(cardPosition(index++, total)) {
                    SettingsRow(
                        title = stringResource(R.string.proxy_core_title),
                        subtitle = if (ui.coreAvailable) null else stringResource(R.string.proxy_state_core_missing),
                        valueText = stringResource(R.string.proxy_core_value, ProxyController.CORE_VERSION),
                    )
                }
                SettingsCard(cardPosition(index++, total)) {
                    SettingsRow(
                        title = stringResource(R.string.proxy_log_title),
                        onClick = { showLog = true },
                    )
                }
                SettingsCard(cardPosition(index, total)) {
                    SettingsRow(
                        title = stringResource(R.string.proxy_export_diag),
                        onClick = { vm.exportDiagnostics() },
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
        }
    }

    if (showAdd) {
        AVBoxAlertDialog(
            onDismissRequest = { if (!ui.busy) showAdd = false },
            title = { Text(stringResource(R.string.proxy_add_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = addInput,
                        onValueChange = { addInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.proxy_add_url)) },
                        minLines = 3,
                        maxLines = 8,
                        enabled = !ui.busy,
                    )
                    OutlinedTextField(
                        value = addName,
                        onValueChange = { addName = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(stringResource(R.string.proxy_add_name)) },
                        enabled = !ui.busy,
                    )
                    Text(
                        text = stringResource(R.string.proxy_add_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (ui.busy) {
                        Text(
                            text = stringResource(R.string.proxy_importing),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showAdd = false }, enabled = !ui.busy) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.import(addName, addInput)
                        showAdd = false
                    },
                    enabled = !ui.busy && addInput.isNotBlank(),
                ) {
                    Text(stringResource(R.string.proxy_confirm_add))
                }
            },
        )
    }

    actionsProfile?.let { profile ->
        AVBoxAlertDialog(
            onDismissRequest = { actionsProfile = null },
            title = { Text(profile.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (profile.id != ui.activeProfileId) {
                        TextButton(
                            onClick = {
                                vm.setActiveProfile(profile.id)
                                actionsProfile = null
                            },
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                        ) {
                            Text(stringResource(R.string.proxy_profile_select))
                        }
                    }
                    if (!profile.sourceUrl.isNullOrBlank()) {
                        TextButton(
                            onClick = {
                                vm.refreshProfile(profile.id)
                                actionsProfile = null
                            },
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                        ) {
                            Text(stringResource(R.string.proxy_profile_refresh))
                        }
                    }
                    TextButton(
                        onClick = {
                            actionsProfile = null
                            deleteTarget = profile
                        },
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                    ) {
                        Text(stringResource(R.string.proxy_profile_delete))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { actionsProfile = null }) {
                    Text(stringResource(R.string.proxy_close))
                }
            },
        )
    }

    deleteTarget?.let { profile ->
        AVBoxAlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.proxy_delete_title)) },
            text = { Text(stringResource(R.string.proxy_delete_message, profile.name)) },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.deleteProfile(profile.id)
                    deleteTarget = null
                }) {
                    Text(stringResource(R.string.common_delete))
                }
            },
        )
    }

    if (showGroups) {
        SelectorDialog(
            title = stringResource(R.string.proxy_group_title),
            options = ui.groups.map { it.name },
            selected = ui.selectedGroup,
            emptyText = stringResource(R.string.proxy_group_empty),
            onDismiss = { showGroups = false },
            onSelect = { name ->
                vm.selectGroup(name)
                showGroups = false
            },
        )
    }

    if (showNodes) {
        val group = ui.currentGroup
        SelectorDialog(
            title = stringResource(R.string.proxy_node_title),
            options = group?.nodes.orEmpty(),
            selected = ui.selectedNode ?: group?.now,
            emptyText = stringResource(R.string.proxy_node_empty),
            onDismiss = { showNodes = false },
            onSelect = { node ->
                group?.let { vm.selectNode(it.name, node) }
                showNodes = false
            },
        )
    }

    if (showDirectAdd) {
        AVBoxAlertDialog(
            onDismissRequest = { showDirectAdd = false },
            title = { Text(stringResource(R.string.proxy_direct_add)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = directInput,
                        onValueChange = { directInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(stringResource(R.string.proxy_direct_input)) },
                    )
                    Text(
                        text = stringResource(R.string.proxy_direct_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showDirectAdd = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (vm.addDirectDomain(directInput)) {
                            showDirectAdd = false
                        } else {
                            Toast.makeText(
                                context,
                                context.getString(R.string.proxy_direct_invalid),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                    enabled = directInput.isNotBlank(),
                ) {
                    Text(stringResource(R.string.proxy_direct_confirm))
                }
            },
        )
    }

    directDelete?.let { domain ->
        AVBoxAlertDialog(
            onDismissRequest = { directDelete = null },
            title = { Text(stringResource(R.string.proxy_direct_delete_title)) },
            text = { Text(stringResource(R.string.proxy_direct_delete_message, domain)) },
            dismissButton = {
                TextButton(onClick = { directDelete = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.removeDirectDomain(domain)
                    directDelete = null
                }) {
                    Text(stringResource(R.string.common_delete))
                }
            },
        )
    }

    if (showLog) {
        AVBoxAlertDialog(
            onDismissRequest = { showLog = false },
            title = { Text(stringResource(R.string.proxy_log_title)) },
            text = {
                val log = remember(showLog) { vm.logTail() }
                Text(
                    text = log.ifBlank { stringResource(R.string.proxy_log_empty) },
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = { showLog = false }) {
                    Text(stringResource(R.string.proxy_close))
                }
            },
        )
    }
}

@Composable
private fun ProxyStatusCard(
    ui: ProxyUiState,
    onToggle: (Boolean) -> Unit,
    onRetry: () -> Unit,
) {
    val statusColor = when (ui.state) {
        ProxyState.Disabled -> MaterialTheme.colorScheme.outline
        ProxyState.Starting, ProxyState.Stopping -> MaterialTheme.colorScheme.tertiary
        is ProxyState.Running -> MaterialTheme.colorScheme.primary
        is ProxyState.Failed -> MaterialTheme.colorScheme.error
    }
    SettingsCard(SettingsCardPosition.SINGLE) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SettingsIconBadge(
                    R.drawable.ic_settings_proxy,
                    contentDescription = stringResource(R.string.settings_proxy_title),
                )
                Spacer(Modifier.size(16.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.proxy_enable_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .background(statusColor, CircleShape),
                        )
                        Spacer(Modifier.size(6.dp))
                        Text(
                            text = proxyStatusText(ui.state),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    val detail = statusDetail(ui)
                    if (detail.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Switch(checked = ui.enabled, onCheckedChange = onToggle)
            }
            if (ui.state is ProxyState.Failed) {
                TextButton(
                    onClick = onRetry,
                    modifier = Modifier.padding(start = 8.dp, bottom = 4.dp),
                ) {
                    Text(stringResource(R.string.proxy_retry))
                }
            }
        }
    }
}

@Composable
private fun statusDetail(ui: ProxyUiState): String {
    val profile = ui.currentProfile
    if (profile == null) return stringResource(R.string.proxy_need_profile)
    val node = ui.selectedNode
    return if (node.isNullOrBlank()) profile.name else "${profile.name} · $node"
}

@Composable
private fun proxyStatusText(state: ProxyState): String {
    return when (state) {
        ProxyState.Disabled -> stringResource(R.string.proxy_state_disabled)
        ProxyState.Starting -> stringResource(R.string.proxy_state_starting)
        is ProxyState.Running -> stringResource(R.string.proxy_state_running, state.port)
        ProxyState.Stopping -> stringResource(R.string.proxy_state_stopping)
        is ProxyState.Failed -> stringResource(R.string.proxy_state_failed, failureText(state.reason))
    }
}

@Composable
private fun failureText(reason: String): String {
    return when (reason) {
        "no_profile" -> stringResource(R.string.proxy_state_no_profile)
        "core_missing" -> stringResource(R.string.proxy_state_core_missing)
        "config_invalid" -> stringResource(R.string.proxy_state_config_invalid)
        "core_start_failed" -> stringResource(R.string.proxy_state_core_start_failed)
        "start_timeout" -> stringResource(R.string.proxy_state_start_timeout)
        "engine_exited" -> stringResource(R.string.proxy_state_engine_exited)
        "port_unavailable" -> stringResource(R.string.proxy_state_port_unavailable)
        "profile_missing" -> stringResource(R.string.proxy_state_profile_missing)
        "no_proxy" -> stringResource(R.string.proxy_state_no_proxy)
        "start_error" -> stringResource(R.string.proxy_state_start_error)
        else -> reason
    }
}

@Composable
private fun profileSubtitle(profile: ProxyProfile): String {
    val parts = ArrayList<String>()
    parts.add(stringResource(R.string.proxy_updated, formatTime(profile.updatedAt)))
    val info = profile.userInfo
    if (info != null && info.hasTraffic) {
        parts.add(
            stringResource(
                R.string.proxy_traffic,
                formatBytes(info.used),
                formatBytes(info.total),
            ),
        )
    }
    if (info != null && info.hasExpire) {
        parts.add(stringResource(R.string.proxy_expire, formatDate(info.expire * 1000L)))
    }
    return parts.joinToString(" · ")
}

@Composable
private fun SelectorDialog(
    title: String,
    options: List<String>,
    selected: String?,
    emptyText: String,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    AVBoxAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            if (options.isEmpty()) {
                Text(emptyText)
            } else {
                Column(modifier = Modifier.fillMaxWidth()) {
                    options.forEach { option ->
                        TextButton(
                            onClick = { onSelect(option) },
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        ) {
                            Text(
                                text = if (option == selected) "✓ $option" else option,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.proxy_close))
            }
        },
    )
}

private fun formatTime(value: Long): String {
    return try {
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(value))
    } catch (_: Throwable) {
        ""
    }
}

private fun formatDate(value: Long): String {
    return try {
        SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(value))
    } catch (_: Throwable) {
        ""
    }
}

private fun formatBytes(value: Long): String {
    if (value <= 0L) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var size = value.toDouble()
    var index = 0
    while (size >= 1024.0 && index < units.lastIndex) {
        size /= 1024.0
        index++
    }
    return if (index == 0) "${value} ${units[index]}" else String.format(Locale.US, "%.1f %s", size, units[index])
}

private fun cardPosition(index: Int, size: Int): SettingsCardPosition = when {
    size <= 1 -> SettingsCardPosition.SINGLE
    index == 0 -> SettingsCardPosition.FIRST
    index == size - 1 -> SettingsCardPosition.LAST
    else -> SettingsCardPosition.MIDDLE
}
