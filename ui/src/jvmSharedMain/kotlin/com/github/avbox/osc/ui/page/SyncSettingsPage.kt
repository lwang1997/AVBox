package com.github.avbox.osc.ui.page

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.components.RestartPromptDialog
import com.github.avbox.osc.ui.components.SettingsCard
import com.github.avbox.osc.ui.components.SettingsCardPosition
import com.github.avbox.osc.ui.components.SettingsGroup
import com.github.avbox.osc.ui.components.SettingsRow
import com.github.avbox.osc.ui.components.SettingsSwitchRow
import com.github.avbox.osc.ui.components.SettingsTestButton
import com.github.avbox.osc.ui.components.SettingsTextFieldRow
import com.github.avbox.osc.ui.components.TopBarActionBox
import com.github.avbox.ui.resources.*
import org.jetbrains.compose.resources.stringResource

private val SectionSpacing = 28.dp
private val CardContentPadding = 20.dp
private val FieldVerticalPadding = 4.dp
private val FieldShape = RoundedCornerShape(10.dp)
private val FieldHeight = 44.dp

@Composable
fun SyncSettingsScreen(
    onNavigateBack: () -> Unit,
    state: SyncSettingsState,
    actions: SyncSettingsActions,
) {
    val showRestartPrompt = remember { mutableStateOf(false) }

    AppTopBarScaffold(
        titleContent = {
            Text(
                text = stringResource(Res.string.settings_sync_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        navigationIcon = {
            TopBarActionBox(Res.drawable.ic_arrow_left, stringResource(Res.string.common_back), onClick = onNavigateBack)
        },
    ) { topPad, _ ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(SectionSpacing),
        ) {
            Spacer(Modifier.height(topPad + 8.dp))

            // WebDAV 服务器
            SettingsGroup(title = stringResource(Res.string.settings_group_webdav)) {
                SettingsCard(SettingsCardPosition.FIRST) {
                    SettingsTextFieldRow(
                        label = stringResource(Res.string.settings_sync_url),
                        value = state.url,
                        onValueChange = actions.setUrl,
                        modifier = Modifier.padding(horizontal = CardContentPadding, vertical = FieldVerticalPadding),
                        placeholder = stringResource(Res.string.settings_sync_url_hint),
                        fieldShape = FieldShape,
                        fieldHeight = FieldHeight,
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsTextFieldRow(
                        label = stringResource(Res.string.settings_sync_user),
                        value = state.user,
                        onValueChange = actions.setUser,
                        modifier = Modifier.padding(horizontal = CardContentPadding, vertical = FieldVerticalPadding),
                        clearable = true,
                        fieldShape = FieldShape,
                        fieldHeight = FieldHeight,
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsTextFieldRow(
                        label = stringResource(Res.string.settings_sync_password),
                        value = state.password,
                        onValueChange = actions.setPassword,
                        modifier = Modifier.padding(horizontal = CardContentPadding, vertical = FieldVerticalPadding),
                        masked = true,
                        fieldShape = FieldShape,
                        fieldHeight = FieldHeight,
                    )
                }
                SettingsCard(SettingsCardPosition.LAST) {
                    Column(modifier = Modifier.padding(CardContentPadding)) {
                        SettingsTestButton(
                            text = stringResource(Res.string.settings_sync_test),
                            onClick = actions.testConnection,
                            loading = state.testing,
                        )
                    }
                }
            }

            // 数据加密（快照压缩 + AES-GCM；留空不加密）
            SettingsGroup(title = stringResource(Res.string.settings_group_encrypt)) {
                SettingsCard(SettingsCardPosition.SINGLE) {
                    SettingsTextFieldRow(
                        label = stringResource(Res.string.settings_sync_encrypt_password),
                        value = state.encryptPassword,
                        onValueChange = actions.setEncryptPassword,
                        modifier = Modifier.padding(horizontal = CardContentPadding, vertical = FieldVerticalPadding),
                        placeholder = stringResource(Res.string.settings_sync_encrypt_hint),
                        masked = true,
                        fieldShape = FieldShape,
                        fieldHeight = FieldHeight,
                    )
                }
            }

            // 自动同步
            SettingsGroup(title = stringResource(Res.string.settings_group_auto)) {
                SettingsCard(SettingsCardPosition.SINGLE) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_sync_auto_enable),
                        subtitle = stringResource(Res.string.settings_sync_auto_subtitle),
                        checked = state.autoEnabled,
                        onCheckedChange = actions.setAuto,
                    )
                }
            }

            // 同步项
            SettingsGroup(title = stringResource(Res.string.settings_group_items)) {
                SettingsCard(SettingsCardPosition.FIRST) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_sync_item_history),
                        checked = state.syncHistory,
                        onCheckedChange = actions.setItemHistory,
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_sync_item_collect),
                        checked = state.syncCollect,
                        onCheckedChange = actions.setItemCollect,
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_sync_item_follow),
                        checked = state.syncFollow,
                        onCheckedChange = actions.setItemFollow,
                    )
                }
                SettingsCard(SettingsCardPosition.LAST) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_sync_item_progress),
                        checked = state.syncProgress,
                        onCheckedChange = actions.setItemProgress,
                    )
                }
            }

            // 手动同步
            SettingsGroup(title = stringResource(Res.string.settings_group_manual)) {
                SettingsCard(SettingsCardPosition.FIRST) {
                    SettingsRow(
                        title = stringResource(Res.string.settings_sync_now),
                        subtitle = stringResource(Res.string.settings_sync_now_subtitle),
                        enabled = !state.busy,
                        onClick = actions.syncNow,
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsRow(
                        title = stringResource(Res.string.settings_sync_upload_settings),
                        subtitle = stringResource(Res.string.settings_sync_settings_subtitle),
                        enabled = !state.busy,
                        onClick = actions.uploadSettings,
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsRow(
                        title = stringResource(Res.string.settings_sync_download_settings),
                        subtitle = stringResource(Res.string.settings_sync_settings_subtitle),
                        enabled = !state.busy,
                        onClick = { actions.downloadSettings { showRestartPrompt.value = true } },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsRow(
                        title = stringResource(Res.string.settings_sync_backup_cookies),
                        subtitle = stringResource(Res.string.settings_sync_backup_cookies_subtitle),
                        enabled = !state.busy,
                        onClick = actions.uploadCookies,
                    )
                }
                SettingsCard(SettingsCardPosition.LAST) {
                    SettingsRow(
                        title = stringResource(Res.string.settings_sync_restore_cookies),
                        subtitle = stringResource(Res.string.settings_sync_restore_cookies_subtitle),
                        enabled = !state.busy,
                        onClick = actions.downloadCookies,
                    )
                }
            }

            // 状态
            SettingsGroup(title = stringResource(Res.string.settings_group_status)) {
                SettingsCard(SettingsCardPosition.SINGLE) {
                    SettingsRow(
                        title = stringResource(Res.string.settings_sync_last),
                        valueText = if (state.lastSyncAt > 0) formatSyncTime(state.lastSyncAt)
                        else stringResource(Res.string.settings_sync_never),
                    )
                }
            }

            Spacer(Modifier.height(48.dp))
        }
    }

    if (showRestartPrompt.value) {
        RestartPromptDialog(Res.string.settings_restart_after_sync) { showRestartPrompt.value = false }
    }
}
