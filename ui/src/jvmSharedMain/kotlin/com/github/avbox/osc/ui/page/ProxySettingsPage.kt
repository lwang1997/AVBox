
package com.github.avbox.osc.ui.page

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.proxy.ProxyProfile
import com.github.avbox.osc.proxy.ProxyState
import com.github.avbox.osc.ui.components.AVBoxBottomSheet
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.components.LocalSheetDismiss
import com.github.avbox.osc.ui.components.LocalSheetDismissThen
import com.github.avbox.osc.ui.components.SearchField
import com.github.avbox.osc.ui.components.SettingsCard
import com.github.avbox.osc.ui.components.SettingsCardPosition
import com.github.avbox.osc.ui.components.SettingsGroup
import com.github.avbox.osc.ui.components.SettingsRow
import com.github.avbox.osc.ui.components.SettingsSwitchRow
import com.github.avbox.osc.ui.components.TopBarActionBox
import com.github.avbox.osc.ui.theme.SuccessGreen
import com.github.avbox.osc.ui.theme.cardContainer
import com.github.avbox.osc.ui.platform.PlatformToast
import com.github.avbox.osc.ui.platform.PlatformBuildInfo
import com.github.avbox.osc.ui.platform.platformCookieShape
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.github.avbox.ui.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource

private val SheetFieldShape = RoundedCornerShape(20.dp)

@Composable
fun ProxySettingsScreen(
    ui: ProxyUiState,
    delay: ProxyDelayState,
    actions: ProxySettingsActions,
    onNavigateBack: () -> Unit,
    onLoadProfileContent: suspend (String) -> String,
) {
    var showAdd by remember { mutableStateOf(false) }
    var actionsProfile by remember { mutableStateOf<ProxyProfile?>(null) }
    var editTarget by remember { mutableStateOf<ProxyProfile?>(null) }
    var deleteTarget by remember { mutableStateOf<ProxyProfile?>(null) }
    var showGroups by remember { mutableStateOf(false) }
    var showNodes by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    var showDomainManage by remember { mutableStateOf(false) }
    var showIpManage by remember { mutableStateOf(false) }
    var showForceDomainManage by remember { mutableStateOf(false) }
    var showForceIpManage by remember { mutableStateOf(false) }
    var showAutoUpdate by remember { mutableStateOf(false) }
    var addInput by remember { mutableStateOf("") }
    var addName by remember { mutableStateOf("") }

    LaunchedEffect(ui.message) {
        val message = ui.message ?: return@LaunchedEffect
        PlatformToast.show(message)
        actions.onClearMessage()
    }

    // 非 Composable 的 onConfirm 回调里要用到的文案，提前在此解析。
    val importingText = stringResource(Res.string.proxy_importing)
    val profileSavedText = stringResource(Res.string.proxy_profile_saved)

    val group = ui.currentGroup
    val node = ui.selectedNode?.takeUnless { it.isBlank() } ?: group?.now
    val running = ui.state is ProxyState.Running
    val canPickNode = group != null && group.selectable && group.nodes.isNotEmpty()
    // 测速结果按分组归属；切了分组旧结果就不显示。
    val delayApplies = delay.group != null && delay.group == group?.name
    val delayResults = if (delayApplies) delay.results else emptyMap()
    val totalNodes = group?.nodes?.size ?: 0
    val testedCount = delayResults.size
    val fastestMs = delayResults.values.filterNotNull().minOrNull()
    val availableCount = delayResults.values.count { it != null }
    val delayText = when {
        delayApplies && delay.testing ->
            stringResource(Res.string.proxy_delay_testing_progress, testedCount, totalNodes)
        delayApplies && fastestMs != null ->
            stringResource(Res.string.proxy_delay_summary, fastestMs ?: 0, availableCount, testedCount)
        delayApplies && delayResults.isNotEmpty() -> stringResource(Res.string.proxy_delay_failed)
        else -> null
    }
    val delayColor = when {
        !delayApplies -> null
        delay.testing -> MaterialTheme.colorScheme.onSurfaceVariant
        fastestMs != null -> SuccessGreen
        else -> MaterialTheme.colorScheme.error
    }

    // 订阅定时更新：0 = 关闭，其余是可选的间隔小时数。
    val autoUpdateHoursOptions = remember { listOf(0, 6, 12, 24, 72) }
    val autoUpdateLabels = listOf(
        autoUpdateLabel(0),
        autoUpdateLabel(6),
        autoUpdateLabel(12),
        autoUpdateLabel(24),
        autoUpdateLabel(72),
    )

    AppTopBarScaffold(
        titleContent = {
            Text(
                text = stringResource(Res.string.settings_proxy_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        navigationIcon = {
            TopBarActionBox(
                Res.drawable.ic_arrow_left,
                stringResource(Res.string.common_back),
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

            ProxyStatusCard(ui = ui, onToggle = actions.onSetEnabled, onRetry = actions.onRetry)

            Spacer(Modifier.height(12.dp))

            SettingsGroup(title = null) {
                SettingsCard(SettingsCardPosition.SINGLE) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.proxy_domestic_title),
                        subtitle = stringResource(
                            if (ui.domesticDirect) Res.string.proxy_domestic_subtitle
                            else Res.string.proxy_domestic_subtitle_off,
                        ),
                        checked = ui.domesticDirect,
                        leadingIconRes = Res.drawable.ic_settings_doh,
                        onCheckedChange = actions.onSetDomesticDirect,
                    )
                }
            }

            Spacer(Modifier.height(28.dp))

            SettingsGroup(title = stringResource(Res.string.proxy_subscription_title)) {
                if (ui.profiles.isEmpty()) {
                    SettingsCard(cardPosition(0, 2)) {
                        EmptyProfilesCard(
                            onAdd = {
                                addInput = ""
                                addName = ""
                                showAdd = true
                            },
                        )
                    }
                    // 没订阅时也显示设置项：等导入订阅才出现容易被当成没实现。
                    SettingsCard(cardPosition(1, 2)) {
                        AutoUpdateRow(hours = ui.autoUpdateHours, onClick = { showAutoUpdate = true })
                    }
                } else {
                    val total = ui.profiles.size + 2
                    ui.profiles.forEachIndexed { index, profile ->
                        SettingsCard(cardPosition(index, total)) {
                            SettingsRow(
                                title = profile.name,
                                subtitle = profileSubtitle(profile),
                                iconRes = Res.drawable.ic_subscribe_source,
                                onClick = { actionsProfile = profile },
                                trailing = {
                                    if (profile.id == ui.activeProfileId) CurrentBadge()
                                },
                            )
                        }
                    }
                    SettingsCard(cardPosition(ui.profiles.size, total)) {
                        SettingsRow(
                            title = stringResource(Res.string.proxy_add),
                            iconRes = Res.drawable.ic_subscribe_add,
                            onClick = {
                                addInput = ""
                                addName = ""
                                showAdd = true
                            },
                        )
                    }
                    SettingsCard(cardPosition(ui.profiles.size + 1, total)) {
                        AutoUpdateRow(hours = ui.autoUpdateHours, onClick = { showAutoUpdate = true })
                    }
                }
            }

            Spacer(Modifier.height(28.dp))

            SettingsGroup(title = stringResource(Res.string.proxy_node_section_title)) {
                SettingsCard(SettingsCardPosition.FIRST) {
                    SettingsRow(
                        title = stringResource(Res.string.proxy_group_title),
                        valueText = ui.selectedGroup ?: stringResource(Res.string.proxy_group_empty),
                        iconRes = Res.drawable.ic_apps,
                        enabled = ui.groups.isNotEmpty(),
                        onClick = { showGroups = true },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsRow(
                        title = stringResource(Res.string.proxy_node_title),
                        subtitle = if (group != null && !group.selectable) {
                            stringResource(Res.string.proxy_node_auto_hint)
                        } else {
                            null
                        },
                        valueText = node ?: stringResource(Res.string.proxy_node_auto),
                        iconRes = Res.drawable.ic_detail_switch_source,
                        enabled = canPickNode,
                        onClick = { showNodes = true },
                    )
                }
                SettingsCard(SettingsCardPosition.LAST) {
                    SettingsRow(
                        title = stringResource(Res.string.proxy_delay_test),
                        valueText = delayText,
                        valueColor = delayColor,
                        iconRes = Res.drawable.ic_settings_source_health,
                        enabled = running && !group?.nodes.isNullOrEmpty(),
                        onClick = {
                            if (!delay.testing) actions.onTestAllDelays(group?.name)
                        },
                    )
                }
            }

            Spacer(Modifier.height(28.dp))

            SettingsGroup(title = stringResource(Res.string.proxy_bypass_title)) {
                SettingsCard(SettingsCardPosition.FIRST) {
                    SettingsRow(
                        title = stringResource(Res.string.proxy_direct_title),
                        subtitle = if (ui.directDomains.isEmpty()) {
                            stringResource(Res.string.proxy_direct_empty)
                        } else {
                            null
                        },
                        valueText = if (ui.directDomains.isNotEmpty()) {
                            stringResource(Res.string.proxy_item_count, ui.directDomains.size)
                        } else {
                            null
                        },
                        iconRes = Res.drawable.ic_settings_doh,
                        onClick = { showDomainManage = true },
                    )
                }
                SettingsCard(SettingsCardPosition.LAST) {
                    SettingsRow(
                        title = stringResource(Res.string.proxy_ip_title),
                        subtitle = if (ui.directIps.isEmpty()) {
                            stringResource(Res.string.proxy_ip_empty)
                        } else {
                            null
                        },
                        valueText = if (ui.directIps.isNotEmpty()) {
                            stringResource(Res.string.proxy_item_count, ui.directIps.size)
                        } else {
                            null
                        },
                        iconRes = Res.drawable.ic_settings_doh,
                        onClick = { showIpManage = true },
                    )
                }
            }

            Spacer(Modifier.height(28.dp))

            SettingsGroup(title = stringResource(Res.string.proxy_force_title)) {
                SettingsCard(SettingsCardPosition.FIRST) {
                    SettingsRow(
                        title = stringResource(Res.string.proxy_force_domain_title),
                        subtitle = if (ui.proxyDomains.isEmpty()) {
                            stringResource(Res.string.proxy_force_domain_empty)
                        } else {
                            null
                        },
                        valueText = if (ui.proxyDomains.isNotEmpty()) {
                            stringResource(Res.string.proxy_item_count, ui.proxyDomains.size)
                        } else {
                            null
                        },
                        iconRes = Res.drawable.ic_settings_proxy,
                        onClick = { showForceDomainManage = true },
                    )
                }
                SettingsCard(SettingsCardPosition.LAST) {
                    SettingsRow(
                        title = stringResource(Res.string.proxy_force_ip_title),
                        subtitle = if (ui.proxyIps.isEmpty()) {
                            stringResource(Res.string.proxy_force_ip_empty)
                        } else {
                            null
                        },
                        valueText = if (ui.proxyIps.isNotEmpty()) {
                            stringResource(Res.string.proxy_item_count, ui.proxyIps.size)
                        } else {
                            null
                        },
                        iconRes = Res.drawable.ic_settings_proxy,
                        onClick = { showForceIpManage = true },
                    )
                }
            }

            Spacer(Modifier.height(28.dp))

            SettingsGroup(title = stringResource(Res.string.proxy_diag_title)) {
                val warning = !ui.webViewSupported
                val total = 3 + if (warning) 1 else 0
                var index = 0
                if (warning) {
                    SettingsCard(cardPosition(index++, total)) {
                        SettingsRow(
                            title = stringResource(Res.string.proxy_webview_unsupported),
                            iconRes = Res.drawable.ic_warning,
                            enabled = false,
                        )
                    }
                }
                SettingsCard(cardPosition(index++, total)) {
                    SettingsRow(
                        title = stringResource(Res.string.proxy_core_title),
                        subtitle = if (ui.coreAvailable) null else stringResource(Res.string.proxy_state_core_missing),
                        valueText = stringResource(Res.string.proxy_core_value, PlatformBuildInfo.proxyCoreVersion),
                        iconRes = Res.drawable.ic_settings_api,
                    )
                }
                SettingsCard(cardPosition(index++, total)) {
                    SettingsRow(
                        title = stringResource(Res.string.proxy_log_title),
                        iconRes = Res.drawable.ic_settings_log,
                        onClick = { showLog = true },
                    )
                }
                SettingsCard(cardPosition(index, total)) {
                    SettingsRow(
                        title = stringResource(Res.string.proxy_export_diag),
                        iconRes = Res.drawable.ic_export,
                        onClick = { actions.onExportDiagnostics() },
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
        }
    }

    if (showAdd) {
        AddProfileSheet(
            url = addInput,
            name = addName,
            onUrlChange = { addInput = it },
            onNameChange = { addName = it },
            onDismiss = { showAdd = false },
            onConfirm = {
                actions.onImport(addName, addInput)
                PlatformToast.show(importingText)
            },
        )
    }

    actionsProfile?.let { profile ->
        ProfileActionsSheet(
            profile = profile,
            active = profile.id == ui.activeProfileId,
            onDismiss = { actionsProfile = null },
            onSelect = { actions.onSelectProfile(profile.id) },
            onEdit = {
                actionsProfile = null
                editTarget = profile
            },
            onRefresh = { actions.onRefreshProfile(profile.id) },
            onDelete = {
                actionsProfile = null
                deleteTarget = profile
            },
        )
    }

    editTarget?.let { profile ->
        EditProfileSheet(
            profile = profile,
            loadContent = { id -> onLoadProfileContent(id) },
            onDismiss = { editTarget = null },
            onConfirm = { name, input, contentChanged ->
                actions.onUpdateProfile(profile.id, name, input)
                PlatformToast.show(if (contentChanged) importingText else profileSavedText)
            },
        )
    }

    deleteTarget?.let { profile ->
        ProxyConfirmSheet(
            title = stringResource(Res.string.proxy_delete_title),
            message = stringResource(Res.string.proxy_delete_message, profile.name),
            onDismiss = { deleteTarget = null },
            onConfirm = {
                actions.onDeleteProfile(profile.id)
                deleteTarget = null
            },
        )
    }

    if (showGroups) {
        ProxyPickerSheet(
            title = stringResource(Res.string.proxy_group_title),
            options = ui.groups.map { it.name },
            selected = ui.selectedGroup,
            emptyText = stringResource(Res.string.proxy_group_empty),
            searchable = false,
            onDismiss = { showGroups = false },
            onSelect = { name -> actions.onSelectGroup(name) },
        )
    }

    if (showNodes) {
        // 打开节点列表就自动开始全量测速（已有结果或正在测时不重复触发）。
        LaunchedEffect(group?.name, running) {
            if (running && group != null && !delay.testing && delay.group != group.name) {
                actions.onTestAllDelays(group.name)
            }
        }
        ProxyPickerSheet(
            title = stringResource(Res.string.proxy_node_title),
            options = group?.nodes.orEmpty(),
            selected = node,
            emptyText = stringResource(Res.string.proxy_node_empty),
            searchable = true,
            delays = delayResults,
            testing = delay.testing,
            onDismiss = { showNodes = false },
            onSelect = { name -> group?.let { actions.onSelectNode(it.name, name) } },
        )
    }

    if (showDomainManage) {
        DirectManageSheet(
            title = stringResource(Res.string.proxy_direct_title),
            items = ui.directDomains,
            emptyText = stringResource(Res.string.proxy_direct_empty),
            inputLabel = stringResource(Res.string.proxy_direct_input),
            hintText = stringResource(Res.string.proxy_direct_hint),
            invalidText = stringResource(Res.string.proxy_direct_invalid),
            deleteDesc = stringResource(Res.string.proxy_direct_delete_title),
            onAdd = { actions.onAddDirectDomain(it) },
            onRemove = { actions.onRemoveDirectDomain(it) },
            onDismiss = { showDomainManage = false },
        )
    }

    if (showIpManage) {
        DirectManageSheet(
            title = stringResource(Res.string.proxy_ip_title),
            items = ui.directIps,
            emptyText = stringResource(Res.string.proxy_ip_empty),
            inputLabel = stringResource(Res.string.proxy_ip_input),
            hintText = stringResource(Res.string.proxy_ip_hint),
            invalidText = stringResource(Res.string.proxy_ip_invalid),
            deleteDesc = stringResource(Res.string.proxy_ip_delete_title),
            onAdd = { actions.onAddDirectIp(it) },
            onRemove = { actions.onRemoveDirectIp(it) },
            onDismiss = { showIpManage = false },
        )
    }

    if (showForceDomainManage) {
        DirectManageSheet(
            title = stringResource(Res.string.proxy_force_domain_title),
            items = ui.proxyDomains,
            emptyText = stringResource(Res.string.proxy_force_domain_empty),
            inputLabel = stringResource(Res.string.proxy_force_domain_input),
            hintText = stringResource(Res.string.proxy_force_domain_hint),
            invalidText = stringResource(Res.string.proxy_direct_invalid),
            deleteDesc = stringResource(Res.string.proxy_force_domain_delete),
            onAdd = { actions.onAddProxyDomain(it) },
            onRemove = { actions.onRemoveProxyDomain(it) },
            onDismiss = { showForceDomainManage = false },
        )
    }

    if (showForceIpManage) {
        DirectManageSheet(
            title = stringResource(Res.string.proxy_force_ip_title),
            items = ui.proxyIps,
            emptyText = stringResource(Res.string.proxy_force_ip_empty),
            inputLabel = stringResource(Res.string.proxy_force_ip_input),
            hintText = stringResource(Res.string.proxy_force_ip_hint),
            invalidText = stringResource(Res.string.proxy_ip_invalid),
            deleteDesc = stringResource(Res.string.proxy_force_ip_delete),
            onAdd = { actions.onAddProxyIp(it) },
            onRemove = { actions.onRemoveProxyIp(it) },
            onDismiss = { showForceIpManage = false },
        )
    }

    if (showAutoUpdate) {
        ProxyPickerSheet(
            title = stringResource(Res.string.proxy_auto_update_title),
            options = autoUpdateLabels,
            selected = autoUpdateLabels.getOrNull(autoUpdateHoursOptions.indexOf(ui.autoUpdateHours)),
            emptyText = "",
            searchable = false,
            onDismiss = { showAutoUpdate = false },
            onSelect = { label ->
                val index = autoUpdateLabels.indexOf(label)
                if (index >= 0) actions.onSetAutoUpdateHours(autoUpdateHoursOptions[index])
            },
        )
    }

    if (showLog) {
        val log = remember(showLog) { actions.onGetLogTail() }
        ProxyLogSheet(log = log, onDismiss = { showLog = false })
    }
}

@Composable
private fun ProxyStatusCard(
    ui: ProxyUiState,
    onToggle: (Boolean) -> Unit,
    onRetry: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val tinted = ui.enabled
    val contentColor = if (tinted) scheme.onPrimaryContainer else scheme.onSurface
    val secondaryColor = contentColor.copy(alpha = 0.72f)
    val failed = ui.state is ProxyState.Failed
    val statusColor = when (ui.state) {
        ProxyState.Disabled -> scheme.outline
        ProxyState.Starting, ProxyState.Stopping -> scheme.tertiary
        is ProxyState.Running -> scheme.primary
        is ProxyState.Failed -> scheme.error
    }
    SettingsCard(
        position = SettingsCardPosition.SINGLE,
        color = if (tinted) scheme.primaryContainer else scheme.cardContainer,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ProxyBadge(
                    iconRes = Res.drawable.ic_settings_proxy,
                    size = 48.dp,
                    container = if (tinted) scheme.surfaceBright else scheme.primaryContainer,
                    content = scheme.onPrimaryContainer,
                )
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(Res.string.proxy_enable_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = contentColor,
                    )
                    Spacer(Modifier.height(3.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .background(statusColor, CircleShape),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = proxyStatusText(ui.state),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (failed) scheme.error else secondaryColor,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Switch(checked = ui.enabled, onCheckedChange = onToggle)
            }

            val profile = ui.currentProfile
            if (profile != null) {
                Spacer(Modifier.height(14.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(if (tinted) scheme.surfaceContainerLow else scheme.surfaceContainer)
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    ProxyInfoLine(
                        label = stringResource(Res.string.proxy_status_subscription),
                        value = profile.name,
                        labelColor = secondaryColor,
                        valueColor = contentColor,
                    )
                    ProxyInfoLine(
                        label = stringResource(Res.string.proxy_node_title),
                        value = ui.selectedNode?.takeUnless { it.isBlank() }
                            ?: stringResource(Res.string.proxy_node_auto),
                        labelColor = secondaryColor,
                        valueColor = contentColor,
                    )
                }
            }

            if (failed) {
                Spacer(Modifier.height(4.dp))
                Button(
                    onClick = onRetry,
                    modifier = Modifier.padding(top = 6.dp),
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = scheme.errorContainer,
                        contentColor = scheme.onErrorContainer,
                    ),
                ) {
                    Text(stringResource(Res.string.proxy_retry))
                }
            }
        }
    }
}

@Composable
private fun ProxyInfoLine(
    label: String,
    value: String,
    labelColor: Color,
    valueColor: Color,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = labelColor,
            maxLines = 1,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = valueColor,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ProxyBadge(
    iconRes: DrawableResource?,
    size: Dp = 40.dp,
    container: Color = MaterialTheme.colorScheme.primaryContainer,
    content: Color = MaterialTheme.colorScheme.onPrimaryContainer,
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(platformCookieShape())
            .background(container),
        contentAlignment = Alignment.Center,
    ) {
        if (iconRes != null) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(size * 0.55f),
            )
        }
    }
}

@Composable
private fun CurrentBadge() {
    Box(
        modifier = Modifier
            .padding(start = 8.dp)
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.primaryContainer)
            .padding(horizontal = 9.dp, vertical = 3.dp),
    ) {
        Text(
            text = stringResource(Res.string.proxy_current),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
    }
}

@Composable
private fun EmptyProfilesCard(onAdd: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ProxyBadge(iconRes = Res.drawable.ic_subscribe_add, size = 48.dp)
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(Res.string.proxy_empty_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(Res.string.proxy_empty_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Button(onClick = onAdd, shape = RoundedCornerShape(50)) {
            Text(stringResource(Res.string.proxy_empty_action))
        }
    }
}

private data class ProxySheetAction(
    val iconRes: DrawableResource?,
    val titleRes: StringResource,
    val destructive: Boolean = false,
    /** 会接着打开另一个弹层时置 true：等本层收完再执行，否则新弹层会被单槽宿主顶掉。 */
    val deferDismiss: Boolean = false,
    val onClick: () -> Unit,
)

@Composable
private fun ProfileActionsSheet(
    profile: ProxyProfile,
    active: Boolean,
    onDismiss: () -> Unit,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onRefresh: () -> Unit,
    onDelete: () -> Unit,
) {
    val actions = buildList {
        if (!active) {
            add(ProxySheetAction(Res.drawable.ic_check, Res.string.proxy_profile_select) { onSelect() })
        }
        add(
            ProxySheetAction(
                iconRes = Res.drawable.ic_edit,
                titleRes = Res.string.proxy_profile_edit,
                deferDismiss = true,
            ) { onEdit() },
        )
        if (!profile.sourceUrl.isNullOrBlank()) {
            add(ProxySheetAction(Res.drawable.ic_settings_sync, Res.string.proxy_profile_refresh) { onRefresh() })
        }
        add(
            ProxySheetAction(
                iconRes = Res.drawable.ic_delete,
                titleRes = Res.string.proxy_profile_delete,
                destructive = true,
            ) { onDelete() },
        )
    }
    AVBoxBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ProxyBadge(iconRes = Res.drawable.ic_subscribe_source, size = 44.dp)
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = profile.name,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = profileSubtitle(profile),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (active) CurrentBadge()
            }
            SettingsGroup(
                title = null,
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 16.dp),
            ) {
                actions.forEachIndexed { index, action ->
                    SettingsCard(cardPosition(index, actions.size)) {
                        ProxyActionRow(action)
                    }
                }
            }
        }
    }
}

@Composable
private fun ProxyActionRow(action: ProxySheetAction) {
    val scheme = MaterialTheme.colorScheme
    val dismiss = LocalSheetDismiss.current
    val dismissThen = LocalSheetDismissThen.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clickable {
                if (action.destructive || action.deferDismiss) {
                    dismissThen { action.onClick() }
                } else {
                    action.onClick()
                    dismiss()
                }
            }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ProxyBadge(
            iconRes = action.iconRes,
            size = 36.dp,
            container = if (action.destructive) scheme.errorContainer else scheme.primaryContainer,
            content = if (action.destructive) scheme.onErrorContainer else scheme.onPrimaryContainer,
        )
        Spacer(Modifier.width(14.dp))
        Text(
            text = stringResource(action.titleRes),
            style = MaterialTheme.typography.titleMedium,
            color = if (action.destructive) scheme.error else scheme.onSurface,
        )
    }
}

@Composable
private fun ProxyConfirmSheet(
    title: String,
    message: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AVBoxBottomSheet(
        onDismissRequest = onDismiss,
        title = title,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        val dismiss = LocalSheetDismiss.current
        val dismissThen = LocalSheetDismissThen.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    onClick = dismiss,
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp),
                    shape = RoundedCornerShape(50),
                ) {
                    Text(stringResource(Res.string.common_cancel))
                }
                Button(
                    onClick = { dismissThen { onConfirm() } },
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp),
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text(stringResource(Res.string.common_delete))
                }
            }
        }
    }
}

@Composable
private fun ProxyPickerSheet(
    title: String,
    options: List<String>,
    selected: String?,
    emptyText: String,
    searchable: Boolean,
    delays: Map<String, Int?> = emptyMap(),
    testing: Boolean = false,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val keyboard = LocalSoftwareKeyboardController.current
    val filtered = remember(options, query) {
        val keyword = query.trim()
        if (keyword.isEmpty()) options else options.filter { it.contains(keyword, ignoreCase = true) }
    }
    AVBoxBottomSheet(
        onDismissRequest = onDismiss,
        title = title,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        val dismiss = LocalSheetDismiss.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (searchable && options.size > 10) {
                SearchField(
                    query = query,
                    onQueryChange = { query = it },
                    onSearch = { keyboard?.hide() },
                    hint = stringResource(Res.string.proxy_node_search),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                )
            }
            if (filtered.isEmpty()) {
                Text(
                    text = if (options.isEmpty()) {
                        emptyText
                    } else {
                        stringResource(Res.string.proxy_node_search_empty)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            } else {
                SettingsGroup(title = null) {
                    filtered.forEachIndexed { index, option ->
                        SettingsCard(
                            position = cardPosition(index, filtered.size),
                            color = MaterialTheme.colorScheme.surfaceBright,
                        ) {
                            ProxyOptionRow(
                                option = option,
                                selected = option == selected,
                                delayMs = if (delays.containsKey(option)) delays[option] else null,
                                delayKnown = delays.containsKey(option),
                                testingRow = testing && !delays.containsKey(option),
                                onClick = {
                                    onSelect(option)
                                    dismiss()
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProxyOptionRow(
    option: String,
    selected: Boolean,
    delayMs: Int? = null,
    delayKnown: Boolean = false,
    testingRow: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = option,
            style = MaterialTheme.typography.titleMedium,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        DelayBadge(delayMs = delayMs, delayKnown = delayKnown, testingRow = testingRow)
        RadioButton(selected = selected, onClick = null)
    }
}

/** 节点行右侧的延迟角标：测到了显示 ms（绿/红），还没轮到显示「…」。 */
@Composable
private fun DelayBadge(
    delayMs: Int?,
    delayKnown: Boolean,
    testingRow: Boolean,
) {
    when {
        delayKnown && delayMs != null -> Text(
            text = stringResource(Res.string.proxy_delay_ok, delayMs),
            style = MaterialTheme.typography.bodyMedium,
            color = SuccessGreen,
            modifier = Modifier.padding(end = 10.dp),
        )

        delayKnown -> Text(
            text = stringResource(Res.string.proxy_delay_failed),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(end = 10.dp),
        )

        testingRow -> Text(
            text = "…",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 10.dp),
        )
    }
}

@Composable
private fun AddProfileSheet(
    url: String,
    name: String,
    onUrlChange: (String) -> Unit,
    onNameChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    ProfileFormSheet(
        title = stringResource(Res.string.proxy_add_title),
        url = url,
        name = name,
        urlLabel = stringResource(Res.string.proxy_add_url),
        hint = stringResource(Res.string.proxy_add_hint),
        confirmLabel = stringResource(Res.string.proxy_confirm_add),
        confirmEnabled = url.isNotBlank(),
        onUrlChange = onUrlChange,
        onNameChange = onNameChange,
        onDismiss = onDismiss,
        onConfirm = onConfirm,
    )
}

/**
 * 编辑已有订阅：名称与内容一次改完。
 * 内容预填当前值（URL 订阅给地址，手动导入给落盘配置），确认时回调告知内容是否真的改过，
 * 没改就只改名字——不联网、不重建配置。
 */
@Composable
private fun EditProfileSheet(
    profile: ProxyProfile,
    loadContent: suspend (String) -> String,
    onDismiss: () -> Unit,
    onConfirm: (name: String, input: String, contentChanged: Boolean) -> Unit,
) {
    val fromUrl = !profile.sourceUrl.isNullOrBlank()
    var input by remember(profile.id) { mutableStateOf(profile.sourceUrl.orEmpty()) }
    var original by remember(profile.id) { mutableStateOf(profile.sourceUrl.orEmpty()) }
    var name by remember(profile.id) { mutableStateOf(profile.name) }
    var loading by remember(profile.id) { mutableStateOf(!fromUrl) }

    LaunchedEffect(profile.id) {
        if (fromUrl) return@LaunchedEffect
        val text = loadContent(profile.id)
        input = text
        original = text
        loading = false
    }

    ProfileFormSheet(
        title = stringResource(Res.string.proxy_edit_title),
        url = input,
        name = name,
        urlLabel = stringResource(
            if (fromUrl) Res.string.proxy_add_url else Res.string.proxy_edit_content,
        ),
        hint = stringResource(
            if (fromUrl) Res.string.proxy_edit_hint_url else Res.string.proxy_edit_hint_content,
        ),
        confirmLabel = stringResource(Res.string.common_save),
        confirmEnabled = !loading && input.isNotBlank(),
        onUrlChange = { input = it },
        onNameChange = { name = it },
        onDismiss = onDismiss,
        onConfirm = { onConfirm(name, input, input.trim() != original.trim()) },
    )
}

@Composable
private fun ProfileFormSheet(
    title: String,
    url: String,
    name: String,
    urlLabel: String,
    hint: String,
    confirmLabel: String,
    confirmEnabled: Boolean,
    onUrlChange: (String) -> Unit,
    onNameChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AVBoxBottomSheet(
        onDismissRequest = onDismiss,
        title = title,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        val dismiss = LocalSheetDismiss.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = url,
                onValueChange = onUrlChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(urlLabel) },
                minLines = 3,
                maxLines = 8,
                shape = SheetFieldShape,
            )
            OutlinedTextField(
                value = name,
                onValueChange = onNameChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(stringResource(Res.string.proxy_add_name)) },
                shape = SheetFieldShape,
            )
            Text(
                text = hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = dismiss) {
                    Text(stringResource(Res.string.common_cancel))
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = {
                        onConfirm()
                        dismiss()
                    },
                    enabled = confirmEnabled,
                    shape = RoundedCornerShape(50),
                ) {
                    Text(confirmLabel)
                }
            }
        }
    }
}

@Composable
private fun DirectManageSheet(
    title: String,
    items: List<String>,
    emptyText: String,
    inputLabel: String,
    hintText: String,
    invalidText: String,
    deleteDesc: String,
    onAdd: (String) -> Boolean,
    onRemove: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var input by remember { mutableStateOf("") }
    AVBoxBottomSheet(
        onDismissRequest = onDismiss,
        title = title,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(inputLabel) },
                shape = SheetFieldShape,
            )
            Text(
                text = hintText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = {
                        if (onAdd(input)) {
                            input = ""
                        } else {
                            PlatformToast.show(invalidText)
                        }
                    },
                    enabled = input.isNotBlank(),
                    shape = RoundedCornerShape(50),
                ) {
                    Text(stringResource(Res.string.proxy_direct_confirm))
                }
            }
            if (items.isEmpty()) {
                Text(
                    text = emptyText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            } else {
                SettingsGroup(title = null) {
                    items.forEachIndexed { index, item ->
                        SettingsCard(
                            position = cardPosition(index, items.size),
                            color = MaterialTheme.colorScheme.surfaceBright,
                        ) {
                            SettingsRow(
                                title = item,
                                showChevron = false,
                                trailing = {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(CircleShape)
                                            .clickable { onRemove(item) },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            painter = painterResource(Res.drawable.ic_delete),
                                            contentDescription = deleteDesc,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AutoUpdateRow(hours: Int, onClick: () -> Unit) {
    SettingsRow(
        title = stringResource(Res.string.proxy_auto_update_title),
        valueText = autoUpdateLabel(hours),
        iconRes = Res.drawable.ic_settings_sync,
        onClick = onClick,
    )
}

@Composable
private fun autoUpdateLabel(hours: Int): String =
    if (hours <= 0) {
        stringResource(Res.string.proxy_auto_update_off)
    } else {
        stringResource(Res.string.proxy_auto_update_value, hours)
    }

@Composable
private fun ProxyLogSheet(log: String, onDismiss: () -> Unit) {
    val empty = log.isBlank()
    AVBoxBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(Res.string.proxy_log_title),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surfaceBright)
                .padding(16.dp),
        ) {
            SelectionContainer {
                Text(
                    text = if (empty) stringResource(Res.string.proxy_log_empty) else log,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = if (empty) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
            }
        }
    }
}

@Composable
private fun proxyStatusText(state: ProxyState): String {
    return when (state) {
        ProxyState.Disabled -> stringResource(Res.string.proxy_state_disabled)
        ProxyState.Starting -> stringResource(Res.string.proxy_state_starting)
        is ProxyState.Running -> stringResource(Res.string.proxy_state_running, state.port)
        ProxyState.Stopping -> stringResource(Res.string.proxy_state_stopping)
        is ProxyState.Failed -> stringResource(Res.string.proxy_state_failed, failureText(state.reason))
    }
}

@Composable
private fun failureText(reason: String): String {
    return when (reason) {
        "no_profile" -> stringResource(Res.string.proxy_state_no_profile)
        "core_missing" -> stringResource(Res.string.proxy_state_core_missing)
        "config_invalid" -> stringResource(Res.string.proxy_state_config_invalid)
        "core_start_failed" -> stringResource(Res.string.proxy_state_core_start_failed)
        "start_timeout" -> stringResource(Res.string.proxy_state_start_timeout)
        "engine_exited" -> stringResource(Res.string.proxy_state_engine_exited)
        "port_unavailable" -> stringResource(Res.string.proxy_state_port_unavailable)
        "profile_missing" -> stringResource(Res.string.proxy_state_profile_missing)
        "no_proxy" -> stringResource(Res.string.proxy_state_no_proxy)
        "start_error" -> stringResource(Res.string.proxy_state_start_error)
        else -> reason
    }
}

@Composable
private fun profileSubtitle(profile: ProxyProfile): String {
    val parts = ArrayList<String>()
    parts.add(stringResource(Res.string.proxy_updated, formatTime(profile.updatedAt)))
    val info = profile.userInfo
    if (info != null && info.hasTraffic) {
        parts.add(
            stringResource(
                Res.string.proxy_traffic,
                formatBytes(info.used),
                formatBytes(info.total),
            ),
        )
    }
    if (info != null && info.hasExpire) {
        parts.add(stringResource(Res.string.proxy_expire, formatDate(info.expire * 1000L)))
    }
    return parts.joinToString(" · ")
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
