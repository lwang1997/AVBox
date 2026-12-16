package com.github.avbox.osc.ui.page

import com.github.avbox.osc.api.AppBootstrap
import android.app.Activity
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import com.github.avbox.osc.R
import com.github.avbox.osc.server.ControlManager
import com.github.avbox.osc.ui.LivePlayActivity
import com.github.avbox.osc.ui.components.AVBoxAlertDialog
import com.github.avbox.osc.ui.components.LocalSheetDismissThen
import com.github.avbox.osc.ui.components.UpdateAvailableDialog
import com.github.avbox.osc.ui.page.MainShell
import com.github.avbox.osc.ui.page.MainShellTab
import com.github.avbox.osc.ui.settings.UiSettingsState
import com.github.avbox.osc.util.ActivityStack
import com.github.avbox.osc.boot.BootGuard
import com.github.avbox.osc.util.update.InstallResult
import com.github.avbox.osc.util.update.UpdateManager
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.config_load_failed
import com.github.avbox.ui.resources.common_retry
import com.github.avbox.ui.resources.common_cancel
import com.github.avbox.ui.resources.ic_tab_following
import com.github.avbox.ui.resources.ic_tab_home
import com.github.avbox.ui.resources.ic_tab_mine
import com.github.avbox.ui.resources.ic_tab_records
import com.github.avbox.ui.resources.tab_following
import com.github.avbox.ui.resources.tab_home
import com.github.avbox.ui.resources.tab_mine
import com.github.avbox.ui.resources.tab_records
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private enum class AppTab(val labelRes: StringResource, val icon: DrawableResource) {
    HOME(Res.string.tab_home, Res.drawable.ic_tab_home),
    RECORDS(Res.string.tab_records, Res.drawable.ic_tab_records),
    FOLLOWING(Res.string.tab_following, Res.drawable.ic_tab_following),
    SETTINGS(Res.string.tab_mine, Res.drawable.ic_tab_mine),
}

/**
 * Android 主壳：只保留平台职责（Boot / 更新弹窗 / 返回退出 / 直播跳转 / ViewModel），
 * 导航壳本体在 `:ui` 的 [MainShell]，与桌面端共用同一份代码。
 */
@Composable
fun MainScreen() {
    LaunchedEffect(Unit) { AppBootstrap.start() }
    val boot by AppBootstrap.state.collectAsState()
    val context = LocalContext.current
    val updateState by UpdateManager.state.collectAsState()
    LaunchedEffect(Unit) { UpdateManager.checkOnLaunch() }
    Box(modifier = Modifier.fillMaxSize()) {
        MainContent()
        if (boot is AppBootstrap.Boot.Error) {
            BootErrorDialog((boot as AppBootstrap.Boot.Error).msg)
        }
        // Boot 完成后再展示更新弹窗，避免与启动错误弹窗叠层
        val prompt = updateState.prompt.takeIf { boot is AppBootstrap.Boot.Ready }
        if (prompt != null) {
            UpdateAvailableDialog(
                info = prompt,
                download = updateState.download,
                checking = updateState.checking,
                muted = UpdateManager.isMuted(prompt.versionName),
                onUpdate = { UpdateManager.startDownload(context.applicationContext, prompt) },
                onCancelDownload = { UpdateManager.cancelDownload() },
                onOpenBrowser = {
                    if (!UpdateManager.openInBrowser(context.applicationContext, prompt)) {
                        Toast.makeText(
                            context,
                            context.getString(R.string.update_open_failed),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                },
                onInstall = { file ->
                    when (UpdateManager.install(context.applicationContext, file)) {
                        InstallResult.NeedPermission -> Toast.makeText(
                            context,
                            context.getString(R.string.update_permission_needed),
                            Toast.LENGTH_LONG,
                        ).show()

                        InstallResult.Failed -> Toast.makeText(
                            context,
                            context.getString(R.string.update_install_failed),
                            Toast.LENGTH_LONG,
                        ).show()

                        InstallResult.Started -> Unit
                    }
                },
                onDismiss = { UpdateManager.dismissPrompt() },
                onMuteChange = { UpdateManager.setMuted(prompt.versionName, it) },
            )
        }
    }
}

@Composable
private fun BootErrorDialog(msg: String) {
    AVBoxAlertDialog(
        onDismissRequest = {},
        dismissible = false,
        title = { Text(stringResource(Res.string.config_load_failed)) },
        text = { Text(msg) },
        confirmButton = {
            val dismissThen = LocalSheetDismissThen.current
            TextButton(onClick = { dismissThen { AppBootstrap.retry() } }) {
                Text(stringResource(Res.string.common_retry))
            }
        },
        dismissButton = {
            val dismissThen = LocalSheetDismissThen.current
            TextButton(onClick = { dismissThen { AppBootstrap.continueOffline() } }) {
                Text(stringResource(Res.string.common_cancel))
            }
        },
    )
}

@Composable
private fun MainContent() {
    val context = LocalContext.current
    val homeViewModel: HomeViewModel = viewModel()

    LaunchedEffect(Unit) {
        if (homeViewModel.defaultLiveLaunched) return@LaunchedEffect
        AppBootstrap.state.collect { boot ->
            if (boot is AppBootstrap.Boot.Ready && !homeViewModel.defaultLiveLaunched) {
                homeViewModel.markDefaultLiveLaunched()
                val disabled = BootGuard.takeSafeDisabledNotice()
                if (disabled.isNotEmpty()) {
                    Toast.makeText(context, context.getString(R.string.toast_source_auto_disabled), Toast.LENGTH_LONG).show()
                }
                if (UiSettingsState.config.defaultLoadLive) {
                    context.startActivity(Intent(context, LivePlayActivity::class.java))
                }
            }
        }
    }

    BackHandler {
        if (homeViewModel.onBackPressedOnce()) {
            ActivityStack.getInstance().finishAllActivity()
            ControlManager.get().stopServer()
            (context as? Activity)?.finishAffinity()
        } else {
            Toast.makeText(context, context.getString(R.string.toast_press_again_to_exit), Toast.LENGTH_SHORT).show()
        }
    }

    MainShell(
        tabs = AppTab.entries.map { MainShellTab(it.labelRes, it.icon) },
        page = { index, contentPadding, selectTab ->
            when (AppTab.entries[index]) {
                AppTab.HOME -> HomePage(
                    vm = homeViewModel,
                    contentPadding = contentPadding,
                    onOpenRecords = { selectTab(AppTab.RECORDS.ordinal) },
                )
                AppTab.RECORDS -> RecordsPage(contentPadding = contentPadding)
                AppTab.FOLLOWING -> FollowingPage(contentPadding = contentPadding)
                AppTab.SETTINGS -> SettingsPage(contentPadding = contentPadding)
            }
        },
        onLiveAction = {
            context.startActivity(Intent(context, LivePlayActivity::class.java))
        },
    )
}
