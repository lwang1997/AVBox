package com.github.avbox.desktop.page

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.github.avbox.desktop.data.DesktopConfigRepository
import com.github.avbox.desktop.data.DesktopSyncConfig
import com.github.avbox.desktop.data.DesktopSyncManager
import com.github.avbox.desktop.data.DesktopSyncSettings
import com.github.avbox.osc.ui.components.AVBoxAlertDialog
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.components.SettingsCard
import com.github.avbox.osc.ui.components.SettingsCardPosition
import com.github.avbox.osc.ui.components.SettingsGroup
import com.github.avbox.osc.ui.components.SettingsSwitchRow
import com.github.avbox.osc.ui.components.TopBarActionBox
import com.github.avbox.osc.ui.platform.PlatformToast
import com.github.avbox.osc.ui.settings.UiSettingsState
import com.github.avbox.osc.util.ApiLineSignal
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.common_back
import com.github.avbox.ui.resources.common_cancel
import com.github.avbox.ui.resources.common_confirm
import com.github.avbox.ui.resources.ic_arrow_left
import com.github.avbox.ui.resources.ic_settings_sync
import com.github.avbox.ui.resources.settings_sync_title
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * 桌面端云同步页：WebDAV 地址/账号/目录 + 手动上传/恢复，可选启动自动上传。
 *
 * 上传/下载对象就是 [com.github.avbox.desktop.data.DesktopBackup] 的 zip，
 * 与「本地备份」共用同一份数据契约，因此两边导出的文件可以互相导入。
 */
@Composable
fun DesktopCloudSyncPage(
    repo: DesktopConfigRepository,
    versionName: String,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(DesktopSyncConfig.url) }
    var remoteDir by remember { mutableStateOf(DesktopSyncConfig.remoteDir) }
    var user by remember { mutableStateOf(DesktopSyncConfig.user) }
    var password by remember { mutableStateOf(DesktopSyncConfig.password) }
    var encryptPassword by remember { mutableStateOf(DesktopSyncConfig.encryptPassword) }
    var autoUpload by remember { mutableStateOf(DesktopSyncConfig.autoEnabled) }
    var syncHistory by remember { mutableStateOf(DesktopSyncSettings.history) }
    var syncCollect by remember { mutableStateOf(DesktopSyncSettings.collect) }
    var syncFollow by remember { mutableStateOf(DesktopSyncSettings.follow) }
    var syncProgress by remember { mutableStateOf(DesktopSyncSettings.progress) }
    var busy by remember { mutableStateOf<String?>(null) }
    var lastTime by remember { mutableStateOf(DesktopSyncConfig.formatLastSync()) }
    var lastResult by remember { mutableStateOf(DesktopSyncConfig.lastResult) }
    var showRestoreConfirm by remember { mutableStateOf(false) }
    var showRestoreDone by remember { mutableStateOf(false) }

    fun refreshStatus() {
        lastTime = DesktopSyncConfig.formatLastSync()
        lastResult = DesktopSyncConfig.lastResult
    }

    fun testConnection() {
        if (busy != null) return
        busy = "test"
        scope.launch {
            val ok = DesktopSyncManager.testConnection()
            busy = null
            PlatformToast.show(if (ok) "连接成功" else "连接失败，请检查地址与账号密码")
        }
    }

    fun upload() {
        if (busy != null) return
        busy = "upload"
        scope.launch {
            when (val outcome = DesktopSyncManager.upload(repo.dataDir, versionName)) {
                is DesktopSyncManager.Outcome.Success -> PlatformToast.show(outcome.message)
                is DesktopSyncManager.Outcome.Failed -> PlatformToast.show(outcome.message)
            }
            busy = null
            refreshStatus()
        }
    }

    fun sync() {
        if (busy != null) return
        busy = "sync"
        scope.launch {
            when (val outcome = DesktopSyncManager.syncData(repo.dataDir, versionName)) {
                is DesktopSyncManager.Outcome.Success -> {
                    UiSettingsState.reload()
                    runCatching { repo.load(useCache = true) }
                    ApiLineSignal.notifyChanged()
                    PlatformToast.show(outcome.message)
                }

                is DesktopSyncManager.Outcome.Failed -> PlatformToast.show(outcome.message)
            }
            busy = null
            refreshStatus()
        }
    }

    fun download() {
        if (busy != null) return
        busy = "download"
        scope.launch {
            when (val outcome = DesktopSyncManager.download(repo.dataDir)) {
                is DesktopSyncManager.Outcome.Success -> {
                    UiSettingsState.reload()
                    runCatching { repo.load(useCache = true) }
                    // 首页/追剧等常驻 tab 按新配置重载
                    ApiLineSignal.notifyChanged()
                    showRestoreDone = true
                    PlatformToast.show(outcome.message)
                }

                is DesktopSyncManager.Outcome.Failed -> PlatformToast.show(outcome.message)
            }
            busy = null
            refreshStatus()
        }
    }

    AppTopBarScaffold(
        titleContent = {
            Text(
                text = stringResource(Res.string.settings_sync_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        navigationIcon = {
            TopBarActionBox(Res.drawable.ic_arrow_left, stringResource(Res.string.common_back), onBack)
        },
    ) { topPad, _ ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = topPad + 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Text(
                text = "双向同步会与手机端/其他电脑做 Last-Write-Wins 合并（历史、收藏、追剧、进度），" +
                    "不会整体覆盖本机；整包备份/恢复用于迁移全部设置，恢复前会二次确认。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            SettingsGroup(title = "WebDAV 服务器") {
                SettingsCard(SettingsCardPosition.SINGLE) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        OutlinedTextField(
                            value = url,
                            onValueChange = { url = it; DesktopSyncConfig.url = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("服务器地址") },
                            placeholder = { Text("https://dav.jianguoyun.com/dav/") },
                        )
                        OutlinedTextField(
                            value = remoteDir,
                            onValueChange = { remoteDir = it; DesktopSyncConfig.remoteDir = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("远端目录") },
                            placeholder = { Text(DesktopSyncConfig.DEFAULT_DIR) },
                        )
                        OutlinedTextField(
                            value = user,
                            onValueChange = { user = it; DesktopSyncConfig.user = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("账号") },
                        )
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it; DesktopSyncConfig.password = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("密码 / 应用密码") },
                            visualTransformation = PasswordVisualTransformation(),
                        )
                        OutlinedTextField(
                            value = encryptPassword,
                            onValueChange = {
                                encryptPassword = it
                                DesktopSyncConfig.encryptPassword = it
                            },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("同步加密密码（可选）") },
                            placeholder = { Text("与手机端保持一致；留空则明文压缩") },
                            visualTransformation = PasswordVisualTransformation(),
                        )
                    }
                }
            }

            SettingsGroup(title = "行为") {
                SettingsCard(SettingsCardPosition.SINGLE) {
                    SettingsSwitchRow(
                        title = "启动时自动同步",
                        subtitle = "启动后与云端做一次双向合并（不会覆盖本机较新的数据）",
                        leadingIconRes = Res.drawable.ic_settings_sync,
                        checked = autoUpload,
                        onCheckedChange = {
                            autoUpload = it
                            DesktopSyncConfig.autoEnabled = it
                        },
                    )
                }
            }

            SettingsGroup(title = "同步项") {
                SettingsCard(SettingsCardPosition.FIRST) {
                    SettingsSwitchRow(
                        title = "观看历史",
                        subtitle = "观看记录与继续观看百分比",
                        checked = syncHistory,
                        onCheckedChange = {
                            syncHistory = it
                            DesktopSyncSettings.history = it
                        },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSwitchRow(
                        title = "收藏",
                        checked = syncCollect,
                        onCheckedChange = {
                            syncCollect = it
                            DesktopSyncSettings.collect = it
                        },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSwitchRow(
                        title = "追剧",
                        subtitle = "追剧列表与已看集数",
                        checked = syncFollow,
                        onCheckedChange = {
                            syncFollow = it
                            DesktopSyncSettings.follow = it
                        },
                    )
                }
                SettingsCard(SettingsCardPosition.LAST) {
                    SettingsSwitchRow(
                        title = "播放进度",
                        subtitle = "每集播放位置与音轨记忆",
                        checked = syncProgress,
                        onCheckedChange = {
                            syncProgress = it
                            DesktopSyncSettings.progress = it
                        },
                    )
                }
            }

            SettingsGroup(title = "操作") {
                SettingsCard(SettingsCardPosition.SINGLE) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        val enabled = busy == null && DesktopSyncConfig.configured
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedButton(onClick = { testConnection() }, enabled = enabled) {
                                Text(if (busy == "test") "测试中…" else "测试连接")
                            }
                            Button(onClick = { sync() }, enabled = enabled) {
                                Text(if (busy == "sync") "同步中…" else "双向同步")
                            }
                            OutlinedButton(onClick = { upload() }, enabled = enabled) {
                                Text(if (busy == "upload") "上传中…" else "上传整包备份")
                            }
                            OutlinedButton(
                                onClick = { showRestoreConfirm = true },
                                enabled = enabled,
                            ) {
                                Text(if (busy == "download") "下载中…" else "整包恢复")
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "上次同步：" + lastTime,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (lastResult.isNotBlank()) {
                            Text(
                                text = lastResult,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            text = "同步文件：" + DesktopSyncConfig.effectiveBase() + "/" +
                                DesktopSyncConfig.REMOTE_DATA_FILE,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "整包备份：" + DesktopSyncConfig.effectiveBase() + "/" +
                                DesktopSyncConfig.REMOTE_FILE,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    if (showRestoreConfirm) {
        AVBoxAlertDialog(
            onDismissRequest = { showRestoreConfirm = false },
            title = { Text("从云端恢复") },
            text = { Text("将下载云端备份并整体覆盖本机的观看记录、收藏、追剧与设置，确定继续？") },
            confirmButton = {
                TextButton(onClick = {
                    showRestoreConfirm = false
                    download()
                }) { Text("继续恢复") }
            },
            dismissButton = {
                TextButton(onClick = { showRestoreConfirm = false }) {
                    Text(stringResource(Res.string.common_cancel))
                }
            },
        )
    }

    if (showRestoreDone) {
        AVBoxAlertDialog(
            onDismissRequest = { showRestoreDone = false },
            title = { Text("恢复完成") },
            text = { Text("云端数据已恢复到本机。部分设置可能需要重启应用后完全生效。") },
            confirmButton = {
                TextButton(onClick = { showRestoreDone = false }) {
                    Text(stringResource(Res.string.common_confirm))
                }
            },
        )
    }
}
