package com.github.avbox.desktop.page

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.avbox.desktop.data.DesktopPanLogin
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.components.RowLeadingIcon
import com.github.avbox.osc.ui.components.TopBarActionBox
import com.github.avbox.osc.ui.platform.PlatformBackHandler
import com.github.avbox.osc.ui.platform.PlatformLoadingIndicator
import com.github.avbox.osc.ui.theme.cardContainer
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.common_back
import com.github.avbox.ui.resources.ic_arrow_left
import com.github.avbox.ui.resources.ic_subscribe_source
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

/**
 * 网盘登录：配置中心里「网盘登录」的桌面实现。
 *
 * 手机端是 jar（`csp_Config`）弹自己的 Android 对话框扫码；桌面端没有 Android UI，
 * 改成用内嵌 WebView 打开网盘官网登录页，登录后把 Cookie 写进 jar 读取的文件：
 * `<ExternalStorage>/TVBox/quark_cookie.txt`（内容 `{"cookie":"…"}`）。
 */
@Composable
fun DesktopPanLoginPage(onBack: () -> Unit, initialTargetId: String? = null) {
    var current by remember {
        mutableStateOf(initialTargetId?.let { id -> DesktopPanLogin.target(id) })
    }
    val target = current
    if (target == null) {
        PanTargetList(onBack = onBack, onPick = { current = it })
    } else {
        PanWebLogin(target = target, onBack = { current = null })
    }
}

@Composable
private fun PanTargetList(
    onBack: () -> Unit,
    onPick: (DesktopPanLogin.Target) -> Unit,
) {
    // 登录页返回后要重算「已登录 / 未登录」，用一个自增版本号触发重组
    var version by remember { mutableStateOf(0) }

    AppTopBarScaffold(
        titleContent = {
            Text(
                text = "网盘登录",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        navigationIcon = {
            TopBarActionBox(
                Res.drawable.ic_arrow_left,
                stringResource(Res.string.common_back),
                onClick = onBack,
            )
        },
    ) { topPad, bottomPad ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(top = topPad),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 8.dp,
                bottom = bottomPad + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    text = "登录后 Cookie 会写入 " + DesktopPanLogin.dataRoot().absolutePath +
                        "，网盘类源重新进入即可生效（无需重启）。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "凭证目录",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(12.dp))
                    TextButton(onClick = {
                        runCatching {
                            java.awt.Desktop.getDesktop().open(DesktopPanLogin.dataRoot())
                        }
                    }) { Text("打开数据目录") }
                }
            }
            items(DesktopPanLogin.targets) { target ->
                PanCard(
                    target = target,
                    version = version,
                    onLogin = { onPick(target) },
                    onLogout = {
                        DesktopPanLogin.clear(target)
                        version++
                    },
                )
            }
            item {
                Text(
                    text = "阿里云盘 / 天翼 / 123 / 迅雷 / 光鸭 的凭证不是 Cookie（jar 里是自家的 token 结构，" +
                        "含 sessionKey、accessToken 等网页登录拿不到的字段），桌面端无法用网页登录产生。" +
                        "这些可以在手机端登录后，把手机 TVBox 目录里对应的 .txt 拷到上面这个目录（jar 读的是同一份文件）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PanCard(
    target: DesktopPanLogin.Target,
    version: Int,
    onLogin: () -> Unit,
    onLogout: () -> Unit,
) {
    val loggedIn = remember(target, version) { DesktopPanLogin.isLoggedIn(target) }
    val shape = RoundedCornerShape(28.dp)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = MaterialTheme.colorScheme.cardContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RowLeadingIcon(Res.drawable.ic_subscribe_source, enabled = true)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = target.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (loggedIn) "已登录" else "未登录",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (loggedIn) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            Spacer(Modifier.width(8.dp))
            if (loggedIn) {
                TextButton(onClick = onLogout) { Text("退出登录") }
            }
            TextButton(onClick = onLogin) { Text(if (loggedIn) "重新登录" else "登录") }
        }
    }
}

@Composable
private fun PanWebLogin(
    target: DesktopPanLogin.Target,
    onBack: () -> Unit,
) {
    var loading by remember { mutableStateOf(true) }
    var saved by remember { mutableStateOf(DesktopPanLogin.isLoggedIn(target)) }
    var hint by remember { mutableStateOf("") }
    var manualOpen by remember { mutableStateOf(false) }
    var manualCookie by remember { mutableStateOf("") }

    DisposableEffect(Unit) {
        onDispose { DesktopWebHost.release() }
    }

    // 轮询 WebView 的 Cookie：出现登录态（__puus / b-user-id）就自动落盘一次。
    LaunchedEffect(target) {
        while (true) {
            delay(1200)
            val cookie = DesktopPanLogin.webViewCookie(target.cookieUrl)
            if (!DesktopPanLogin.looksLoggedIn(target, cookie)) continue
            if (!saved && DesktopPanLogin.save(target, cookie)) {
                saved = true
                hint = "登录成功，已保存 Cookie（返回后重新进入网盘分类生效）"
            }
        }
    }

    PlatformBackHandler { onBack() }

    AppTopBarScaffold(
        titleContent = {
            Text(
                text = target.name,
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        navigationIcon = {
            TopBarActionBox(
                Res.drawable.ic_arrow_left,
                stringResource(Res.string.common_back),
                onClick = onBack,
            )
        },
        actions = {
            TextButton(onClick = {
                loading = true
                DesktopWebHost.load(target.loginUrl)
            }) { Text("刷新") }
            // 兜底：内嵌 WebView 万一加载不出来（企业网络/内核渲染问题），
            // 直接用系统浏览器登录，再把 Cookie 粘回来（工具栏「粘贴 Cookie」）。
            TextButton(onClick = {
                runCatching {
                    java.awt.Desktop.getDesktop().browse(java.net.URI.create(target.loginUrl))
                }.onFailure { hint = "打不开系统浏览器：" + it.message }
            }) { Text("系统浏览器") }
            TextButton(onClick = { manualOpen = true }) { Text("粘贴 Cookie") }
            TextButton(onClick = {
                val cookie = DesktopPanLogin.webViewCookie(target.cookieUrl)
                if (cookie.isBlank()) {
                    hint = "还没拿到 Cookie，请先在页面里完成登录"
                } else if (DesktopPanLogin.save(target, cookie)) {
                    saved = true
                    hint = "已保存 Cookie"
                } else {
                    hint = "保存失败，请检查数据目录权限"
                }
            }) { Text("完成登录") }
        },
    ) { topPad, bottomPad ->
        Column(Modifier.fillMaxSize().padding(top = topPad)) {
            if (hint.isNotEmpty()) {
                Text(
                    text = hint,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                // 注意：这里不能给 update 传「重新 load」。
                // SwingPanel 的 update 每次重组都会执行，而 onLoading 又会改 state 触发重组，
                // 两者叠加就是「加载 → 重组 → 再加载」的死循环，页面永远白屏（表现为卡死）。
                SwingPanel(
                    factory = {
                        DesktopWebHost.attach(
                            url = target.loginUrl,
                            onLoading = { loading = it },
                            ua = DesktopWebHost.DESKTOP_UA,
                        )
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                if (loading) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            PlatformLoadingIndicator(Modifier.size(40.dp))
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = "正在加载" + target.name + " 登录页…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(bottomPad))
        }
    }

    if (manualOpen) {
        AlertDialog(
            onDismissRequest = { manualOpen = false },
            title = { Text("粘贴 ${target.name} Cookie") },
            text = {
                Column {
                    Text(
                        text = "在浏览器登录后按 F12 → Network → 任意请求 → 复制 Cookie 请求头的值。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = manualCookie,
                        onValueChange = { manualCookie = it },
                        modifier = Modifier.fillMaxWidth().height(140.dp),
                        placeholder = { Text("k1=v1; k2=v2") },
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (DesktopPanLogin.save(target, manualCookie)) {
                        saved = true
                        hint = "已保存 Cookie"
                        manualOpen = false
                    } else {
                        hint = "Cookie 为空，未保存"
                    }
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { manualOpen = false }) { Text("取消") }
            },
        )
    }
}
