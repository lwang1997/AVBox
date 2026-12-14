package com.github.avbox.osc.ui.page

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast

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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

import com.github.avbox.osc.server.ControlManager
import com.github.avbox.osc.ui.components.SettingsCard
import com.github.avbox.osc.ui.components.SettingsCardPosition
import com.github.avbox.osc.ui.components.SettingsGroup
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

import org.jetbrains.compose.resources.stringResource

/**
 * 局域网网络调试：把本地服务（9978）里的 `/netlog` 面板地址给用户，
 * 同一 Wi-Fi 下的手机/电脑用浏览器打开即可实时看网络请求与站点日志。
 *
 * 页面与会话都在本地服务里，这里只负责展示地址、记录开关和两个动作（复制、开浏览器）。
 */
@Composable
fun LanNetLogPanel(bottomPadding: Dp) {
    val context = LocalContext.current
    val address = remember {
        runCatching { ControlManager.get().getAddress(false) + "netlog" }.getOrDefault("")
    }
    val copyLabel = stringResource(Res.string.netlog_lan_copy)
    val openLabel = stringResource(Res.string.netlog_lan_open)
    val copiedText = stringResource(Res.string.netlog_lan_copied)
    var recording by remember { mutableStateOf(NetLog.enabled) }

    Column(
        Modifier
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
                    if (address.isBlank()) {
                        Text(
                            text = stringResource(Res.string.netlog_lan_unavailable),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    } else {
                        Text(
                            text = address,
                            style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(
                                onClick = {
                                    copyAddress(context, address)
                                    Toast.makeText(context, copiedText, Toast.LENGTH_SHORT).show()
                                },
                            ) { Text(copyLabel) }
                            FilledTonalButton(onClick = { openBrowser(context, address) }) { Text(openLabel) }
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
                }
            }
        }
    }
}

private fun copyAddress(context: Context, address: String) {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    manager.setPrimaryClip(ClipData.newPlainText("netlog", address))
}

private fun openBrowser(context: Context, address: String) {
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(address)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }.onFailure {
        Toast.makeText(context, it.message ?: "no browser", Toast.LENGTH_SHORT).show()
    }
}
