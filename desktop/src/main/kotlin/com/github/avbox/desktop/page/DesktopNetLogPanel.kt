package com.github.avbox.desktop.page

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.avbox.desktop.DesktopNetLogServer
import com.github.avbox.osc.ui.components.SettingsCard
import com.github.avbox.osc.ui.components.SettingsCardPosition
import com.github.avbox.osc.ui.components.SettingsGroup
import com.github.avbox.osc.ui.platform.PlatformToast
import com.github.avbox.osc.util.net.NetLog
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.netlog_lan_copied
import com.github.avbox.ui.resources.netlog_lan_copy
import com.github.avbox.ui.resources.netlog_lan_desc
import com.github.avbox.ui.resources.netlog_lan_hint
import com.github.avbox.ui.resources.netlog_lan_open
import com.github.avbox.ui.resources.netlog_lan_record_desc
import com.github.avbox.ui.resources.netlog_lan_record_off
import com.github.avbox.ui.resources.netlog_lan_record_on
import com.github.avbox.ui.resources.netlog_lan_title
import com.github.avbox.ui.resources.netlog_lan_unavailable
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

/**
 * 局域网网络日志面板：与手机端 LanNetLogPanel 同版式（说明 + 地址 + 复制/打开 + 记录开关）。
 *
 * 桌面的监听端口由 [DesktopNetLogServer] 自己管理，所以多一个「开启 / 关闭面板」的入口。
 */
@Composable
fun DesktopNetLogPanel(bottomPadding: Dp, modifier: Modifier = Modifier) {
    var url by remember { mutableStateOf(DesktopNetLogServer.url()) }
    var count by remember { mutableIntStateOf(NetLog.size()) }
    var recording by remember { mutableStateOf(NetLog.enabled) }
    val copiedText = stringResource(Res.string.netlog_lan_copied)

    LaunchedEffect(Unit) {
        while (true) {
            count = NetLog.size()
            recording = NetLog.enabled
            delay(1000)
        }
    }

    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = bottomPadding + 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SettingsGroup(title = stringResource(Res.string.netlog_lan_title)) {
            SettingsCard(SettingsCardPosition.SINGLE) {
                Column(
                    Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = stringResource(Res.string.netlog_lan_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val current = url
                    if (current.isNullOrBlank()) {
                        Text(
                            text = stringResource(Res.string.netlog_lan_unavailable),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        FilledTonalButton(
                            onClick = {
                                url = DesktopNetLogServer.start()
                                if (url == null) PlatformToast.show("面板启动失败，请查看日志")
                            },
                        ) { Text("开启面板") }
                    } else {
                        Text(
                            text = current,
                            style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(
                                onClick = {
                                    copyToClipboard(current)
                                    PlatformToast.show(copiedText)
                                },
                            ) { Text(stringResource(Res.string.netlog_lan_copy)) }
                            FilledTonalButton(onClick = { openInBrowser(current) }) {
                                Text(stringResource(Res.string.netlog_lan_open))
                            }
                        }
                    }
                    Text(
                        text = stringResource(Res.string.netlog_lan_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = stringResource(
                                    if (recording) Res.string.netlog_lan_record_on else Res.string.netlog_lan_record_off,
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = stringResource(Res.string.netlog_lan_record_desc),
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
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "缓冲 " + count + " 条（上限 600，只在内存里滚动，不落盘）。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        if (!url.isNullOrBlank()) {
                            TextButton(
                                onClick = {
                                    DesktopNetLogServer.stop()
                                    url = null
                                },
                            ) { Text("关闭面板") }
                        }
                    }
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
