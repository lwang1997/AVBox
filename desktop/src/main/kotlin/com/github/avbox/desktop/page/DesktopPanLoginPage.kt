package com.github.avbox.desktop.page

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.avbox.desktop.data.DesktopPanCookieGrabber
import com.github.avbox.desktop.data.DesktopPanLogin
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.components.RowLeadingIcon
import com.github.avbox.osc.ui.components.TopBarActionBox
import com.github.avbox.osc.ui.platform.PlatformToast
import com.github.avbox.osc.ui.theme.cardContainer
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.common_back
import com.github.avbox.ui.resources.ic_arrow_left
import com.github.avbox.ui.resources.ic_subscribe_source
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

/**
 * 网盘登录：桌面端自己的实现（不再经过 jar 的「配置中心」）。
 *
 * 两种取凭证方式：
 * 1. **一键登录（默认）**：用独立配置目录起一个带 DevTools 调试端口的 Edge/Chrome，
 *    用户在窗口里正常登录，后台通过 CDP 的 `Storage.getCookies` 直接把 HttpOnly 也读出来，
 *    命中登录态自动落盘并关闭浏览器窗口 —— 不用手抄 Cookie；
 * 2. **手动粘贴**：没有 Edge/Chrome 或调试端口起不来时的兜底。
 *
 * 内嵌 JavaFX WebView 已彻底放弃（jpackage runtime 缺模块 + JFXPanel 在本机画不出内容 +
 * 会把 Compose 布局搅乱），所以这里零 AWT 组件。
 */
@Composable
fun DesktopPanLoginPage(
    onBack: () -> Unit,
    initialTargetId: String? = null,
    autoGrabTargetId: String? = null,
) {
    // 登录/退出后重算「已登录 / 未登录」
    var version by remember { mutableStateOf(0) }
    val dataRoot = remember { DesktopPanLogin.dataRoot().absolutePath }
    var pasteTarget by remember {
        mutableStateOf(initialTargetId?.let { id -> DesktopPanLogin.target(id) })
    }
    var pasteText by remember { mutableStateOf("") }
    var browseHint by remember { mutableStateOf("") }
    var pasteSaving by remember { mutableStateOf(false) }

    // 一键登录（自动读 Cookie）的进度状态
    var grabTarget by remember { mutableStateOf<DesktopPanLogin.Target?>(null) }
    var grabStatus by remember { mutableStateOf("") }
    var grabCancelled by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun openManual(target: DesktopPanLogin.Target) {
        pasteText = ""
        pasteTarget = target
        val opened = runCatching {
            java.awt.Desktop.getDesktop().browse(java.net.URI.create(target.loginUrl))
        }.isSuccess
        browseHint = if (opened) {
            "已在系统浏览器打开" + target.name + "，登录完成后按下面的步骤把 Cookie 粘回来。"
        } else {
            "打不开系统浏览器，请手动访问 " + target.loginUrl
        }
    }

    fun startGrab(target: DesktopPanLogin.Target) {
        if (DesktopPanCookieGrabber.findBrowser() == null) {
            browseHint = "没找到 Edge / Chrome，已改用「手动粘贴」；也可以用浏览器登录后把 Cookie 粘回来。"
            openManual(target)
            return
        }
        grabCancelled = false
        grabStatus = "正在启动浏览器…"
        grabTarget = target
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                DesktopPanCookieGrabber.grab(
                    target = target,
                    onStatus = { text -> scope.launch { grabStatus = text } },
                    cancelled = { grabCancelled },
                )
            }
            grabTarget = null
            com.github.avbox.osc.util.AppLog.i(
                "echo-desktop pan login result ok=" + result.ok + " cookies=" + result.cookieCount + " " + result.message,
            )
            browseHint = target.name + "：" + result.message
            if (result.ok) {
                version++
            } else {
                PlatformToast.show(result.message)
            }
        }
    }

    // 旧版只写了 Cookie 的夸克/UC 凭证在 jar 眼里是「未登录」（它要求 cookie+nickname+member_type），
    // 进页面时静默补一次，用户不用重新登录。
    LaunchedEffect(Unit) {
        val fixed = withContext(Dispatchers.IO) { DesktopPanLogin.repairIncomplete() }
        if (fixed > 0) version++
    }

    // 自检用：直接触发一次自动登录，走和点「登录」完全相同的链路（含协程/IO 调度）。
    var autoStarted by remember { mutableStateOf(false) }
    LaunchedEffect(autoGrabTargetId) {
        val id = autoGrabTargetId ?: return@LaunchedEffect
        if (autoStarted) return@LaunchedEffect
        autoStarted = true
        DesktopPanLogin.target(id)?.let { startGrab(it) }
    }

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
                    text = "点「登录」会弹出一个浏览器窗口，登录完成后自动读取 Cookie（含 HttpOnly，不用手抄）。" +
                        "取到的 Cookie 写入 " + dataRoot + "，网盘类源重新进入即刻生效（无需重启）。" +
                        "如果自动读取失败，可以点「手动」按步骤粘贴。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (browseHint.isNotEmpty()) {
                item {
                    Text(
                        text = browseHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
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
                        }.onFailure { browseHint = "打开目录失败：" + it.message }
                    }) { Text("打开数据目录") }
                }
            }
            items(DesktopPanLogin.targets) { target ->
                PanCard(
                    target = target,
                    version = version,
                    onLogin = { startGrab(target) },
                    onManual = { openManual(target) },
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

    // 自动读取进度
    val grabbing = grabTarget
    if (grabbing != null) {
        AlertDialog(
            onDismissRequest = { /* 只能点取消，避免误关后后台还在轮询 */ },
            title = { Text("正在登录 " + grabbing.name) },
            text = {
                Column {
                    Text(
                        text = grabStatus,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "登录成功后会自动保存 Cookie 并关闭这个浏览器窗口，不用手动复制。" +
                            "浏览器用的是 AVBox 自己的配置目录，不影响你平时用的那个浏览器。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    grabCancelled = true
                    grabStatus = "正在取消…"
                }) { Text("取消") }
            },
        )
    }

    val target = pasteTarget
    if (target != null) {
        AlertDialog(
            onDismissRequest = { pasteTarget = null },
            title = { Text("粘贴 " + target.name + " Cookie") },
            text = {
                Column {
                    Text(
                        text = "1. 在刚打开的浏览器页面里完成登录\n" +
                            "2. 按 F12 → Network（网络）→ 随便点一条本网站的请求\n" +
                            "3. 在 Request Headers 里找到 Cookie，整行值复制过来",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "只要值里出现 " + target.loginKeys.joinToString(" / ") + " 就说明登录态拿到了。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = pasteText,
                        onValueChange = { pasteText = it },
                        modifier = Modifier.fillMaxWidth().height(150.dp),
                        placeholder = { Text("k1=v1; k2=v2; …") },
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !pasteSaving,
                    onClick = {
                        val value = pasteText.trim()
                        when {
                            value.isEmpty() -> PlatformToast.show("Cookie 为空，未保存")
                            !DesktopPanLogin.looksLoggedIn(target, value) ->
                                PlatformToast.show("这段 Cookie 里没有登录态（缺 " + target.loginKeys.joinToString(" / ") + "）")
                            else -> {
                                // 夸克/UC 还要拿昵称与会员类型，jar 才认这份凭证（网络请求，不能放主线程）
                                pasteSaving = true
                                browseHint = "正在校验 " + target.name + " 登录态…"
                                scope.launch {
                                    val account = withContext(Dispatchers.IO) {
                                        DesktopPanLogin.fetchAccount(target, value)
                                    }
                                    val ok = withContext(Dispatchers.IO) {
                                        if (target.memberApi != null && account == null) {
                                            false
                                        } else {
                                            DesktopPanLogin.save(target, value, account)
                                        }
                                    }
                                    pasteSaving = false
                                    if (ok) {
                                        version++
                                        pasteTarget = null
                                        browseHint = "已保存 " + target.name + " 凭证" +
                                            (account?.nickname?.let { "（" + it + "）" } ?: "") +
                                            "，返回重进网盘分类即可。"
                                    } else if (target.memberApi != null && account == null) {
                                        browseHint = ""
                                        PlatformToast.show("账号接口不认这段 Cookie，请确认浏览器里已登录后再复制")
                                    } else {
                                        PlatformToast.show("保存失败，请检查数据目录权限")
                                    }
                                }
                            }
                        }
                    },
                ) { Text(if (pasteSaving) "校验中…" else "保存") }
            },
            dismissButton = {
                TextButton(onClick = {
                    pasteTarget = null
                    runCatching {
                        java.awt.Desktop.getDesktop().browse(java.net.URI.create(target.loginUrl))
                    }
                }) { Text("再开一次浏览器") }
            },
        )
    }
}

@Composable
private fun PanCard(
    target: DesktopPanLogin.Target,
    version: Int,
    onLogin: () -> Unit,
    onManual: () -> Unit,
    onLogout: () -> Unit,
) {
    // 读文件放 IO 线程：Compose 的测量期间不该做磁盘 IO
    val loggedIn by produceState(initialValue = false, target, version) {
        value = withContext(Dispatchers.IO) { DesktopPanLogin.isLoggedIn(target) }
    }
    val account by produceState<DesktopPanLogin.Account?>(initialValue = null, target, version) {
        value = withContext(Dispatchers.IO) { DesktopPanLogin.savedAccount(target) }
    }
    val nickname = account?.nickname.orEmpty()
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
                    text = when {
                        !loggedIn -> "未登录"
                        nickname.isNotEmpty() -> "已登录 · " + nickname
                        else -> "已登录"
                    },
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
            } else {
                TextButton(onClick = onManual) { Text("手动") }
            }
            TextButton(onClick = onLogin) { Text(if (loggedIn) "重新登录" else "登录") }
        }
    }
}
