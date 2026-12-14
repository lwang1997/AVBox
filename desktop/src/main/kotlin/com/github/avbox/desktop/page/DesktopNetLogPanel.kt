package com.github.avbox.desktop.page

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.github.avbox.desktop.DesktopNetLogServer
import com.github.avbox.osc.ui.components.SettingsCard
import com.github.avbox.osc.ui.components.SettingsCardPosition
import com.github.avbox.osc.ui.components.SettingsGroup
import com.github.avbox.osc.ui.platform.PlatformToast
import com.github.avbox.osc.util.net.NetLog
import kotlinx.coroutines.delay

/**
 * 局域网网络日志面板：开一个只读的 Web 页面（`/netlog`），
 * 手机或另一台电脑用浏览器打开就能看到本机发出的 HTTP 请求。
 */
@Composable
fun DesktopNetLogPanel(modifier: Modifier = Modifier) {
    var url by remember { mutableStateOf(DesktopNetLogServer.url()) }
    var count by remember { mutableIntStateOf(NetLog.size()) }
    var recording by remember { mutableStateOf(NetLog.enabled) }

    LaunchedEffect(Unit) {
        while (true) {
            count = NetLog.size()
            recording = NetLog.enabled
            delay(1000)
        }
    }

    Column(
        modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SettingsGroup(title = "局域网网络日志") {
            SettingsCard(SettingsCardPosition.SINGLE) {
                Column(
                    Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "在同一个 Wi-Fi / 局域网内的手机或电脑浏览器里打开下面的地址，" +
                            "即可实时查看 App 的网络请求与站点日志（站点、动作、域名、路径、状态码、耗时）。" +
                            "敏感查询参数已打码。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val current = url
                    if (current == null) {
                        Text(
                            text = "面板未开启",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Text(
                            text = current,
                            style = MaterialTheme.typography.titleSmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                url = DesktopNetLogServer.start()
                                if (url == null) PlatformToast.show("面板启动失败，请查看日志")
                            },
                            enabled = current == null,
                        ) { Text("开启面板") }
                        TextButton(
                            onClick = { current?.let { copyToClipboard(it) } },
                            enabled = current != null,
                        ) { Text("复制地址") }
                        TextButton(
                            onClick = { openInBrowser(current) },
                            enabled = current != null,
                        ) { Text("在浏览器打开") }
                        TextButton(
                            onClick = {
                                DesktopNetLogServer.stop()
                                url = null
                            },
                            enabled = current != null,
                        ) { Text("关闭") }
                    }
                }
            }
        }
        SettingsGroup(title = "采集说明") {
            SettingsCard(SettingsCardPosition.SINGLE) {
                Column(
                    Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = if (recording) "正在记录网络请求与站点日志" else "已关闭记录",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "关闭后不再采集新的日志（已记录的仍可在页面查看），设置会保留；" +
                                    "总开关「日志记录」关闭时同样不采集。",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = recording,
                            onCheckedChange = {
                                recording = it
                                NetLog.enabled = it
                            },
                        )
                    }
                    Text(
                        text = "缓冲 " + count + " 条（上限 600，只在内存里滚动，不落盘）。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "只统计宿主侧共享 OkHttpClient 的请求；源脚本内部自建的请求不经过它，" +
                            "因此不会出现在面板里。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "面板监听 0.0.0.0，同网段的人都能访问，看完记得关闭；" +
                            "9978 的 /cache、/file 仍然只绑本机回环。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private fun openInBrowser(url: String?) {
    if (url.isNullOrBlank()) return
    runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(url)) }
        .onFailure { PlatformToast.show("打开浏览器失败：" + (it.message ?: "未知错误")) }
}
