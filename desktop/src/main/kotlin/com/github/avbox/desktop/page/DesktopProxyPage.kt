package com.github.avbox.desktop.page

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.github.avbox.desktop.data.DesktopProxy
import com.github.avbox.desktop.data.DesktopProxySubscription
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.components.SettingsCard
import com.github.avbox.osc.ui.components.SettingsCardPosition
import com.github.avbox.osc.ui.components.SettingsGroup
import com.github.avbox.osc.ui.components.SettingsSwitchRow
import com.github.avbox.osc.ui.components.TopBarActionBox
import com.github.avbox.osc.ui.platform.PlatformToast
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.common_back
import com.github.avbox.ui.resources.ic_arrow_left
import com.github.avbox.ui.resources.ic_settings_proxy
import com.github.avbox.ui.resources.settings_proxy_title
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import java.io.File

/**
 * 桌面端网络代理页：手动 HTTP / SOCKS5 上游代理。
 *
 * 保存后立即清空连接池并生效；本机与私有网段始终直连（见 `ProxyRuntime.isBypassed`）。
 */
@Composable
fun DesktopProxyPage(onBack: () -> Unit) {
    var enabled by remember { mutableStateOf(DesktopProxy.enabled) }
    var type by remember { mutableStateOf(DesktopProxy.type) }
    var host by remember { mutableStateOf(DesktopProxy.host) }
    var portText by remember { mutableStateOf(DesktopProxy.port.toString()) }
    var user by remember { mutableStateOf(DesktopProxy.user) }
    var password by remember { mutableStateOf(DesktopProxy.password) }

    fun apply() {
        DesktopProxy.applyNow()
        PlatformToast.show("代理已应用：" + DesktopProxy.describe())
    }

    AppTopBarScaffold(
        titleContent = {
            Text(
                text = stringResource(Res.string.settings_proxy_title),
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
                text = "代理统一作用于配置拉取、站点请求与视频播放；本机、私有网段和局域网域名始终直连。" +
                    "关闭后回落到系统代理设置。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            var subUrl by remember { mutableStateOf(DesktopProxySubscription.url) }
            var nodes by remember { mutableStateOf(DesktopProxySubscription.cachedNodes()) }
            var subBusy by remember { mutableStateOf(false) }
            var selectedNode by remember { mutableStateOf(DesktopProxySubscription.selectedName) }
            val scope = rememberCoroutineScope()

            fun useNode(node: DesktopProxySubscription.Node) {
                DesktopProxySubscription.applyNode(node)
                enabled = true
                type = node.type
                host = node.server
                portText = node.port.toString()
                user = node.user
                password = node.password
                selectedNode = node.name
                PlatformToast.show("已切换到 " + node.name)
            }

            fun handleResult(result: Result<List<DesktopProxySubscription.Node>>) {
                result.onSuccess { list ->
                    nodes = list
                    PlatformToast.show("解析到 ${list.size} 个可用节点")
                }.onFailure {
                    PlatformToast.show("订阅更新失败：" + (it.message ?: "未知错误"))
                }
            }

            SettingsGroup(title = "代理订阅") {
                SettingsCard(SettingsCardPosition.SINGLE) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedTextField(
                            value = subUrl,
                            onValueChange = {
                                subUrl = it
                                DesktopProxySubscription.url = it
                            },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("订阅地址（Clash / Mihomo YAML）") },
                            placeholder = { Text("https://example.com/sub?token=...") },
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                enabled = !subBusy,
                                onClick = {
                                    subBusy = true
                                    scope.launch {
                                        handleResult(DesktopProxySubscription.updateSubscription(subUrl))
                                        subBusy = false
                                    }
                                },
                            ) { Text(if (subBusy) "更新中…" else "更新订阅") }
                            TextButton(
                                enabled = !subBusy,
                                onClick = {
                                    scope.launch {
                                        val file = withContext(Dispatchers.IO) { chooseYamlFile() }
                                            ?: return@launch
                                        handleResult(DesktopProxySubscription.importFile(file))
                                    }
                                },
                            ) { Text("从文件导入") }
                        }
                        Text(
                            text = if (nodes.isEmpty()) {
                                "尚未解析到节点。订阅里的 SS / VMess / Trojan 等节点需要代理内核，桌面端会跳过。"
                            } else {
                                "可用节点 ${nodes.size} 个，仅支持 HTTP / SOCKS5 直连。"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        nodes.take(200).forEach { node ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { useNode(node) }
                                    .padding(vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = node.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = node.type.uppercase() + " " + node.server + ":" + node.port,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                TextButton(onClick = { useNode(node) }) {
                                    Text(if (selectedNode == node.name) "使用中" else "使用")
                                }
                            }
                        }
                    }
                }
            }

            SettingsGroup(title = "代理服务器") {
                SettingsCard(SettingsCardPosition.SINGLE) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        SettingsSwitchRow(
                            title = "启用代理",
                            subtitle = DesktopProxy.describe(),
                            leadingIconRes = Res.drawable.ic_settings_proxy,
                            checked = enabled,
                            onCheckedChange = {
                                enabled = it
                                DesktopProxy.enabled = it
                                apply()
                            },
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            FilterChip(
                                selected = type == DesktopProxy.TYPE_HTTP,
                                onClick = {
                                    type = DesktopProxy.TYPE_HTTP
                                    DesktopProxy.type = type
                                },
                                label = { Text("HTTP") },
                            )
                            FilterChip(
                                selected = type == DesktopProxy.TYPE_SOCKS5,
                                onClick = {
                                    type = DesktopProxy.TYPE_SOCKS5
                                    DesktopProxy.type = type
                                },
                                label = { Text("SOCKS5") },
                            )
                        }
                        OutlinedTextField(
                            value = host,
                            onValueChange = { host = it; DesktopProxy.host = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("代理地址") },
                            placeholder = { Text("127.0.0.1") },
                        )
                        OutlinedTextField(
                            value = portText,
                            onValueChange = {
                                portText = it.filter { ch -> ch.isDigit() }.take(5)
                                portText.toIntOrNull()?.let { port -> DesktopProxy.port = port }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("端口") },
                            placeholder = { Text("7890") },
                        )
                        OutlinedTextField(
                            value = user,
                            onValueChange = { user = it; DesktopProxy.user = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("账号（可选）") },
                        )
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it; DesktopProxy.password = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("密码（可选）") },
                            visualTransformation = PasswordVisualTransformation(),
                        )
                        Button(onClick = { apply() }) {
                            Text("保存并应用")
                        }
                    }
                }
            }

            Text(
                text = "说明：视频播放通过 mpv 的 http-proxy 生效。若使用 SOCKS5 且当前 mpv 构建不支持，" +
                    "视频可能仍直连，此时建议改用本机代理软件提供的 HTTP 端口。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun chooseYamlFile(): File? {
    var selected: File? = null
    runCatching {
        javax.swing.SwingUtilities.invokeAndWait {
            val chooser = javax.swing.JFileChooser().apply {
                fileSelectionMode = javax.swing.JFileChooser.FILES_ONLY
                dialogTitle = "选择 Clash / Mihomo 配置文件"
                fileFilter = javax.swing.filechooser.FileNameExtensionFilter(
                    "YAML / 文本",
                    "yaml",
                    "yml",
                    "txt",
                )
            }
            if (chooser.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) {
                selected = chooser.selectedFile
            }
        }
    }
    return selected
}
