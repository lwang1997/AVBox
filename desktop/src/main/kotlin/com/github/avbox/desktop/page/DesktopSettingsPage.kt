package com.github.avbox.desktop.page

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import com.github.avbox.desktop.data.DesktopBackup
import com.github.avbox.desktop.data.DesktopConfigRepository
import com.github.avbox.desktop.data.DesktopSourceClient
import com.github.avbox.desktop.data.DesktopUpdateChecker
import com.github.avbox.desktop.data.DesktopUpdateInfo
import com.github.avbox.osc.api.TmdbApi
import com.github.avbox.osc.api.TmdbPoster
import com.github.avbox.osc.io.FileUtils
import com.github.avbox.osc.net.HttpClients
import com.github.avbox.osc.ui.components.AVBoxAlertDialog
import com.github.avbox.osc.ui.components.AVBoxBottomSheet
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.components.SettingsCard
import com.github.avbox.osc.ui.components.SettingsCardPosition
import com.github.avbox.osc.ui.components.SettingsGroup
import com.github.avbox.osc.ui.components.SettingsOptionMenuRow
import com.github.avbox.osc.ui.components.SettingsRow
import com.github.avbox.osc.ui.components.SettingsSwitchRow
import com.github.avbox.osc.ui.components.TopBarActionBox
import com.github.avbox.osc.ui.page.AppInfoHeaderCard
import com.github.avbox.osc.ui.page.ConfigTmdbActions
import com.github.avbox.osc.ui.page.ConfigTmdbScreen
import com.github.avbox.osc.ui.page.ConfigTmdbState
import com.github.avbox.osc.ui.page.DetailPlayUi
import com.github.avbox.osc.ui.page.PlaySettingsPlatform
import com.github.avbox.osc.ui.page.PlaySettingsScreen
import com.github.avbox.osc.ui.page.PreferenceSettingsScreen
import com.github.avbox.osc.ui.page.ThemeSettingsScreen
import com.github.avbox.osc.ui.page.TmdbPosterStyle
import com.github.avbox.osc.ui.page.TmdbTest
import com.github.avbox.osc.ui.platform.PlatformBackHandler
import com.github.avbox.osc.ui.platform.PlatformToast
import com.github.avbox.osc.ui.settings.UiSettingsState
import com.github.avbox.osc.util.ApiLineSignal
import com.github.avbox.osc.util.HistoryHelper
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.osc.util.SearchSettingsState
import com.github.avbox.osc.util.TmdbImageQuality
import com.github.avbox.ui.resources.*
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

private enum class SettingsRoute { Home, Theme, Play, Preference, Config, SourceTools, Log, Local, CloudSync, Proxy }

private fun formatUpdateSize(bytes: Long): String = when {
    bytes <= 0 -> "0 B"
    bytes >= 1024L * 1024 * 1024 ->
        String.format(java.util.Locale.US, "%.2f GB", bytes / 1073741824.0)
    bytes >= 1024L * 1024 ->
        String.format(java.util.Locale.US, "%.1f MB", bytes / 1048576.0)
    bytes >= 1024 ->
        String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}

/**
 * 桌面端「我的」：设置中心。
 *
 * 主题 / 播放 / 偏好 / TMDB 四页直接复用 `:ui` 的共享实现（与手机端同一份代码），
 * 桌面专属的只有配置地址、日志与关于。
 */
@Composable
fun DesktopSettingsPage(
    repo: DesktopConfigRepository,
    client: DesktopSourceClient,
    versionName: String,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    /** 二级设置页开关：进入后隐藏左侧 tab 栏。 */
    onSecondaryOpenChange: (Boolean) -> Unit = {},
) {
    var route by remember { mutableStateOf(SettingsRoute.Home) }
    // 桌面端「详情页播放」：新窗口 / 当前界面（手机端的全屏/小窗在桌面无意义）
    var detailPlayInline by remember { mutableStateOf(DesktopPlayMode.inline) }
    val startPad = contentPadding.calculateStartPadding(LocalLayoutDirection.current)
    val bottomPad = contentPadding.calculateBottomPadding()

    PlatformBackHandler(enabled = route != SettingsRoute.Home) { route = SettingsRoute.Home }

    val secondaryOpen = route != SettingsRoute.Home
    LaunchedEffect(secondaryOpen) { onSecondaryOpenChange(secondaryOpen) }
    DisposableEffect(Unit) { onDispose { onSecondaryOpenChange(false) } }

    val back = { route = SettingsRoute.Home }
    when (route) {
        SettingsRoute.Home -> SettingsHome(
            repo = repo,
            versionName = versionName,
            startPad = startPad,
            bottomPad = bottomPad,
            onOpen = { route = it },
        )

        SettingsRoute.Theme -> SettingsPageFrame(startPad, bottomPad) {
            ThemeSettingsScreen(onNavigateBack = back)
        }

        SettingsRoute.Play -> SettingsPageFrame(startPad, bottomPad) {
            PlaySettingsScreen(
                onNavigateBack = back,
                platform = PlaySettingsPlatform(
                    kernelTypes = listOf(PlaySettingsPlatform.DEFAULT_KERNEL),
                    kernelName = { "libmpv" },
                    // 桌面走 libmpv：隐藏内核/渲染/缩放/Exo 解码/预热/隧道/AAC/触摸手势/预加载缓存等无效项
                    mobileOnlyOptions = false,
                ),
            )
        }

        SettingsRoute.Preference -> SettingsPageFrame(startPad, bottomPad) {
            PreferenceSettingsScreen(
                onNavigateBack = back,
                hideMobilePlaybackOptions = true,
                detailPlayUi = DetailPlayUi(
                    labels = listOf("新窗口播放", "直接在当前界面播放"),
                    selectedIndex = if (detailPlayInline) 1 else 0,
                    onSelect = { index ->
                        detailPlayInline = index == 1
                        DesktopPlayMode.setInline(detailPlayInline)
                    },
                ),
            ) { DesktopPreferenceExtras() }
        }

        SettingsRoute.Config -> SettingsPageFrame(startPad, bottomPad) {
            DesktopConfigManagePage(repo = repo, onBack = back)
        }

        SettingsRoute.SourceTools -> SettingsPageFrame(startPad, bottomPad) {
            DesktopSourceToolsPage(repo = repo, client = client, onBack = back)
        }

        SettingsRoute.Log -> SettingsPageFrame(startPad, bottomPad) {
            DesktopLogSettings(onBack = back)
        }

        SettingsRoute.Local -> SettingsPageFrame(startPad, bottomPad) {
            DesktopLocalPage(repo = repo, onBack = back)
        }

        SettingsRoute.CloudSync -> SettingsPageFrame(startPad, bottomPad) {
            DesktopCloudSyncPage(
                repo = repo,
                versionName = versionName,
                onBack = back,
            )
        }

        SettingsRoute.Proxy -> SettingsPageFrame(startPad, bottomPad) {
            DesktopProxyPage(onBack = back)
        }
    }
}

/** 侧栏/底栏占位；共享设置页不知道 MainShell 的导航形态，由这里统一让位。 */
@Composable
private fun SettingsPageFrame(
    startPad: androidx.compose.ui.unit.Dp,
    bottomPad: androidx.compose.ui.unit.Dp,
    content: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxSize().padding(start = startPad, bottom = bottomPad)) { content() }
}

/** 偏好设置里的桌面专属项：与共享设置项同一套卡片/开关样式。 */
@Composable
private fun DesktopPreferenceExtras() {
    var closeToTray by remember {
        mutableStateOf(runCatching { KV.get("desktop_close_to_tray", true) }.getOrDefault(true))
    }
    Spacer(Modifier.height(28.dp))
    SettingsGroup(title = null) {
        SettingsCard(SettingsCardPosition.SINGLE) {
            SettingsSwitchRow(
                title = "关闭 / 最小化到托盘",
                subtitle = "窗口关闭或最小化时隐藏到系统托盘，可从托盘图标恢复",
                leadingIconRes = Res.drawable.ic_settings_preference,
                checked = closeToTray,
                onCheckedChange = {
                    closeToTray = it
                    KV.put("desktop_close_to_tray", it)
                },
            )
        }
    }
}

@Composable
private fun SettingsHome(
    repo: DesktopConfigRepository,
    versionName: String,
    startPad: androidx.compose.ui.unit.Dp,
    bottomPad: androidx.compose.ui.unit.Dp,
    onOpen: (SettingsRoute) -> Unit,
) {
    val uiConfig = UiSettingsState.config
    val historyIndex = SearchSettingsState.config.historyNumIndex
    val dohOptions = remember { HttpClients.dnsHttpsList }
    var cacheText by remember { mutableStateOf(FileUtils.formatCacheSize(FileUtils.cacheSize())) }
    var showClearCache by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    // 本地备份：导出走保存对话框，恢复走「选文件 → 二次确认 → 整表替换」
    val scope = rememberCoroutineScope()
    var backupBusy by remember { mutableStateOf(false) }
    var pendingRestore by remember { mutableStateOf<File?>(null) }
    var showRestoreConfirm by remember { mutableStateOf(false) }
    var showRestartPrompt by remember { mutableStateOf(false) }
    var updateInfo by remember { mutableStateOf<DesktopUpdateInfo?>(null) }
    var checkingUpdate by remember { mutableStateOf(false) }
    var updateBusy by remember { mutableStateOf(false) }
    var updateProgress by remember { mutableStateOf<Pair<Long, Long>?>(null) }

    // 原版 SettingsPageUi：历史条数与 DOH 选项都在进入页面时格式化好，直接喂给下拉行。
    val historyOptions = (0..2).map { index ->
        stringResource(Res.string.settings_history_limit_value, HistoryHelper.getHisNum(index))
    }
    val dohLabels = dohOptions.mapIndexed { index, name ->
        if (index == 0) stringResource(Res.string.common_off) else name
    }
    val dohIndex = uiConfig.dohIndex.coerceIn(0, (dohLabels.size - 1).coerceAtLeast(0))
    val cacheClearedText = stringResource(Res.string.toast_cache_cleared)
    val exportDoneText = stringResource(Res.string.toast_backup_exported)
    val exportFailedText = stringResource(Res.string.toast_backup_export_failed)
    val importEmptyText = stringResource(Res.string.toast_backup_empty)
    val importFailedPrefix = stringResource(Res.string.toast_backup_import_failed, "")

    AppTopBarScaffold(
        topBarStartInset = startPad,
        titleContent = {
            Text(
                text = stringResource(Res.string.tab_mine),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
    ) { topPad, _ ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(start = startPad, bottom = bottomPad + 8.dp),
            verticalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            Spacer(Modifier.height(topPad + 20.dp))
            AppInfoHeaderCard(
                versionName = versionName,
                checking = checkingUpdate,
                availableVersion = updateInfo?.tag,
                onVersionClick = {
                    if (!checkingUpdate) {
                        checkingUpdate = true
                        scope.launch {
                            val info = runCatching { DesktopUpdateChecker.fetchLatest() }.getOrNull()
                            checkingUpdate = false
                            when {
                                info == null -> PlatformToast.show("检查更新失败，请稍后重试")
                                DesktopUpdateChecker.isNewer(info, versionName) -> updateInfo = info
                                else -> PlatformToast.show("已是最新版本")
                            }
                        }
                    }
                },
            )

            // 分组一：配置与管理入口（与手机端设置首页同序）
            SettingsGroup(title = null) {
                SettingsCard(SettingsCardPosition.FIRST) {
                    SettingsRow(
                        title = stringResource(Res.string.settings_config_manage),
                        subtitle = stringResource(Res.string.settings_config_manage_subtitle),
                        iconRes = Res.drawable.ic_settings_api,
                        onClick = { onOpen(SettingsRoute.Config) },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsRow(
                        title = stringResource(Res.string.settings_theme),
                        subtitle = stringResource(Res.string.settings_theme_subtitle),
                        iconRes = Res.drawable.ic_settings_theme,
                        onClick = { onOpen(SettingsRoute.Theme) },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsRow(
                        title = stringResource(Res.string.settings_play),
                        subtitle = stringResource(Res.string.settings_play_subtitle),
                        iconRes = Res.drawable.ic_settings_play,
                        onClick = { onOpen(SettingsRoute.Play) },
                    )
                }
                SettingsCard(SettingsCardPosition.LAST) {
                    SettingsRow(
                        title = stringResource(Res.string.settings_preference_title),
                        subtitle = stringResource(Res.string.settings_preference_subtitle),
                        iconRes = Res.drawable.ic_settings_preference,
                        onClick = { onOpen(SettingsRoute.Preference) },
                    )
                }
            }

            // 分组二：默认启动页 / 历史上限 / DOH / 网络代理
            SettingsGroup(title = null) {
                SettingsCard(SettingsCardPosition.FIRST) {
                    SettingsOptionMenuRow(
                        title = stringResource(Res.string.settings_default_page),
                        subtitle = stringResource(Res.string.settings_default_page_subtitle),
                        iconRes = Res.drawable.ic_settings_start,
                        valueText = stringResource(
                            if (uiConfig.defaultLoadLive) Res.string.common_live else Res.string.common_vod,
                        ),
                        options = listOf(
                            stringResource(Res.string.common_vod),
                            stringResource(Res.string.common_live),
                        ),
                        selectedIndex = if (uiConfig.defaultLoadLive) 1 else 0,
                        onSelect = { idx -> UiSettingsState.defaultLoadLive = idx == 1 },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsOptionMenuRow(
                        title = stringResource(Res.string.settings_history_limit),
                        subtitle = stringResource(Res.string.settings_history_limit_subtitle),
                        iconRes = Res.drawable.ic_settings_history,
                        valueText = historyOptions.getOrNull(historyIndex).orEmpty(),
                        options = historyOptions,
                        selectedIndex = historyIndex,
                        onSelect = { SearchSettingsState.historyNumIndex = it },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsOptionMenuRow(
                        title = "DOH",
                        subtitle = stringResource(Res.string.settings_doh_subtitle),
                        iconRes = Res.drawable.ic_settings_doh,
                        valueText = dohLabels.getOrNull(dohIndex).orEmpty(),
                        options = dohLabels,
                        selectedIndex = dohIndex,
                        onSelect = { UiSettingsState.dohIndex = it },
                    )
                }
                SettingsCard(SettingsCardPosition.LAST) {
                    SettingsRow(
                        title = stringResource(Res.string.settings_proxy_title),
                        subtitle = stringResource(Res.string.settings_proxy_subtitle),
                        iconRes = Res.drawable.ic_settings_proxy,
                        onClick = { onOpen(SettingsRoute.Proxy) },
                    )
                }
            }

            // 桌面专属：本地文件
            SettingsGroup(title = null) {
                SettingsCard(SettingsCardPosition.SINGLE) {
                    SettingsRow(
                        title = "本地文件",
                        subtitle = "选择文件夹，直接播放本地视频",
                        iconRes = Res.drawable.ic_file_choose,
                        onClick = { onOpen(SettingsRoute.Local) },
                    )
                }
            }

            // 分组三：多端同步 / 备份 / 缓存 / 源诊断 / 日志 / 关于 / GitHub
            SettingsGroup(title = null) {
                SettingsCard(SettingsCardPosition.FIRST) {
                    SettingsRow(
                        title = stringResource(Res.string.settings_sync_title),
                        subtitle = stringResource(Res.string.settings_sync_subtitle),
                        iconRes = Res.drawable.ic_settings_sync,
                        onClick = { onOpen(SettingsRoute.CloudSync) },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsRow(
                        title = stringResource(Res.string.settings_backup_export),
                        subtitle = "导出观看记录、收藏、追剧与设置到 zip 文件",
                        iconRes = Res.drawable.ic_export,
                        onClick = {
                            if (!backupBusy) {
                                pickBackupSaveTarget(
                                    dir = DesktopBackup.backupDir(repo.dataDir),
                                    defaultName = DesktopBackup.defaultFileName(),
                                )?.let { target ->
                                    scope.launch {
                                        backupBusy = true
                                        runCatching { DesktopBackup.exportTo(repo.dataDir, target, versionName) }
                                            .onSuccess { file ->
                                                PlatformToast.show(exportDoneText + ": " + file.absolutePath)
                                            }
                                            .onFailure { PlatformToast.show(exportFailedText) }
                                        backupBusy = false
                                    }
                                }
                            }
                        },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsRow(
                        title = stringResource(Res.string.settings_backup_import),
                        subtitle = "从 zip 备份恢复本机观看数据与设置（覆盖）",
                        iconRes = Res.drawable.ic_file_choose,
                        onClick = {
                            if (!backupBusy) {
                                pickBackupFile()?.let {
                                    pendingRestore = it
                                    showRestoreConfirm = true
                                }
                            }
                        },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsRow(
                        title = stringResource(Res.string.settings_clear_cache),
                        subtitle = stringResource(Res.string.settings_clear_cache_subtitle),
                        valueText = cacheText,
                        iconRes = Res.drawable.ic_delete,
                        onClick = { showClearCache = true },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsRow(
                        title = stringResource(Res.string.settings_source_tools_title),
                        subtitle = stringResource(Res.string.settings_source_tools_subtitle),
                        iconRes = Res.drawable.ic_settings_source_debug,
                        onClick = { onOpen(SettingsRoute.SourceTools) },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsRow(
                        title = stringResource(Res.string.settings_logs_title),
                        subtitle = stringResource(Res.string.settings_logs_subtitle),
                        iconRes = Res.drawable.ic_settings_log,
                        onClick = { onOpen(SettingsRoute.Log) },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsRow(
                        title = stringResource(Res.string.settings_about),
                        subtitle = stringResource(Res.string.settings_about_subtitle),
                        iconRes = Res.drawable.ic_settings_about,
                        onClick = { showAbout = true },
                    )
                }
                SettingsCard(SettingsCardPosition.LAST) {
                    SettingsRow(
                        title = stringResource(Res.string.settings_github),
                        subtitle = stringResource(Res.string.settings_github_subtitle),
                        iconRes = Res.drawable.ic_settings_github,
                        onClick = { openGithub() },
                    )
                }
            }
        }
    }

    if (showClearCache) {
        AVBoxAlertDialog(
            onDismissRequest = { showClearCache = false },
            title = { Text(stringResource(Res.string.settings_clear_cache)) },
            text = { Text(stringResource(Res.string.settings_clear_cache_confirm_text)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearCache = false
                        FileUtils.clearCache()
                        TmdbPoster.clearCachedPosters()
                        cacheText = FileUtils.formatCacheSize(FileUtils.cacheSize())
                        PlatformToast.show(cacheClearedText)
                    },
                ) { Text(stringResource(Res.string.common_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { showClearCache = false }) {
                    Text(stringResource(Res.string.common_cancel))
                }
            },
        )
    }

    val restoreFile = pendingRestore
    if (showRestoreConfirm && restoreFile != null) {
        AVBoxAlertDialog(
            onDismissRequest = {
                showRestoreConfirm = false
                pendingRestore = null
            },
            title = { Text(stringResource(Res.string.settings_backup_confirm_title)) },
            text = { Text(stringResource(Res.string.settings_backup_confirm_text)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRestoreConfirm = false
                        pendingRestore = null
                        scope.launch {
                            backupBusy = true
                            when (val result = DesktopBackup.importFrom(repo.dataDir, restoreFile)) {
                                is DesktopBackup.ImportResult.Success -> {
                                    UiSettingsState.reload()
                                    showRestartPrompt = true
                                    runCatching { repo.load(useCache = true) }
                                    // 首页/追剧等 tab 常驻，不重建；用信号让它们按新配置重载
                                    ApiLineSignal.notifyChanged()
                                }

                                is DesktopBackup.ImportResult.Empty -> PlatformToast.show(importEmptyText)
                                is DesktopBackup.ImportResult.Failed ->
                                    PlatformToast.show(importFailedPrefix + result.message)
                            }
                            backupBusy = false
                        }
                    },
                ) { Text(stringResource(Res.string.common_confirm)) }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showRestoreConfirm = false
                        pendingRestore = null
                    },
                ) { Text(stringResource(Res.string.common_cancel)) }
            },
        )
    }

    if (showRestartPrompt) {
        AVBoxAlertDialog(
            onDismissRequest = { showRestartPrompt = false },
            title = { Text(stringResource(Res.string.toast_backup_imported)) },
            text = { Text(stringResource(Res.string.settings_restart_after_backup)) },
            confirmButton = {
                TextButton(onClick = { showRestartPrompt = false }) {
                    Text(stringResource(Res.string.common_confirm))
                }
            },
        )
    }

    updateInfo?.let { info ->
        val installer = info.installerAsset()
        AVBoxAlertDialog(
            onDismissRequest = { if (!updateBusy) updateInfo = null },
            title = { Text("发现新版本 " + info.tag) },
            text = {
                Column(
                    Modifier
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = info.notes.ifBlank { "本次更新暂无说明" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    updateProgress?.let { (done, total) ->
                        val percent = if (total > 0) (done * 100 / total) else 0
                        Text(
                            text = "正在下载安装包：$percent%  " +
                                formatUpdateSize(done) + " / " + formatUpdateSize(total),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                    }
                    TextButton(
                        onClick = {
                            runCatching {
                                java.awt.Desktop.getDesktop().browse(java.net.URI(info.pageUrl))
                            }
                        },
                        modifier = Modifier.padding(top = 4.dp),
                    ) { Text("打开发布页") }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !updateBusy,
                    onClick = {
                        if (updateBusy) return@TextButton
                        if (installer == null) {
                            updateInfo = null
                            runCatching {
                                java.awt.Desktop.getDesktop().browse(java.net.URI(info.pageUrl))
                            }
                            return@TextButton
                        }
                        updateBusy = true
                        updateProgress = 0L to installer.size
                        scope.launch {
                            val file = DesktopUpdateChecker.downloadInstaller(
                                asset = installer,
                                dir = File(repo.dataDir, "updates"),
                            ) { done, total -> updateProgress = done to total }
                            updateBusy = false
                            updateProgress = null
                            if (file == null) {
                                PlatformToast.show("下载失败，请打开发布页手动下载")
                            } else {
                                val launched = DesktopUpdateChecker.launchInstaller(file)
                                updateInfo = null
                                PlatformToast.show(
                                    if (launched) "安装程序已启动" else "安装包已保存：" + file.absolutePath,
                                )
                            }
                        }
                    },
                ) {
                    Text(
                        when {
                            updateBusy -> "下载中…"
                            installer != null -> "下载并安装"
                            else -> "打开发布页"
                        },
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { if (!updateBusy) updateInfo = null }) {
                    Text(stringResource(Res.string.common_cancel))
                }
            },
        )
    }

    if (showAbout) {
        // 原版 AboutSheet：只展示版本号与免责声明
        AVBoxBottomSheet(onDismissRequest = { showAbout = false }) {
            Text(
                text = stringResource(Res.string.settings_about_version, versionName),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(Res.string.settings_about_disclaimer),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

/** 打开项目仓库：与原版一致，交给系统默认浏览器。 */
private fun openGithub() {
    runCatching {
        java.awt.Desktop.getDesktop().browse(java.net.URI("https://github.com/lwang1997/AVBox"))
    }
}

/** 备份写入位置：AWT 保存对话框，默认落在数据目录的 backup 子目录。 */
private fun pickBackupSaveTarget(dir: File, defaultName: String): File? {
    dir.mkdirs()
    val dialog = FileDialog(null as Frame?, "导出备份", FileDialog.SAVE)
    dialog.directory = dir.absolutePath
    dialog.file = defaultName
    dialog.isVisible = true
    val picked = dialog.file ?: return null
    val base = dialog.directory ?: return null
    val file = File(base, picked)
    return if (file.name.endsWith(".zip", ignoreCase = true)) file
    else File(file.parentFile, file.name + ".zip")
}

/** 备份读取来源：AWT 打开对话框，只筛 zip。 */
private fun pickBackupFile(): File? {
    val dialog = FileDialog(null as Frame?, "选择备份文件", FileDialog.LOAD)
    dialog.setFilenameFilter { _, name -> name.endsWith(".zip", ignoreCase = true) }
    dialog.file = "*.zip"
    dialog.isVisible = true
    val picked = dialog.file ?: return null
    val dir = dialog.directory ?: return null
    return File(dir, picked)
}

/** 配置管理页的 TMDB 分段内容（与原版共用同一个 `ConfigTmdbScreen`）。 */
@Composable
internal fun DesktopTmdbPane() {
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf(loadTmdbState()) }
    var testing by remember { mutableStateOf(TmdbTest.None) }

    val keyRequired = stringResource(Res.string.tmdb_key_required)
    val apiOk = stringResource(Res.string.tmdb_test_api_ok)
    val apiFail = stringResource(Res.string.tmdb_test_api_fail)
    val imageOk = stringResource(Res.string.tmdb_test_image_ok)
    val imageFail = stringResource(Res.string.tmdb_test_image_fail)

    fun commitBase(base: String, isApi: Boolean) {
        val normalized = TmdbApi.normalizeBaseUrl(base)
        if (isApi) {
            KV.put(KVKeys.TMDB_API_BASE, normalized)
            state = state.copy(
                apiBase = normalized,
                apiBaseError = normalized.isNotEmpty() && !TmdbApi.isValidBaseUrl(normalized),
            )
        } else {
            KV.put(KVKeys.TMDB_IMAGE_BASE, normalized)
            state = state.copy(
                imageBase = normalized,
                imageBaseError = normalized.isNotEmpty() && !TmdbApi.isValidBaseUrl(normalized),
            )
        }
        TmdbPoster.notifyConfigChanged()
    }

    fun test(isApi: Boolean) {
        if (testing != TmdbTest.None) return
        val apiKey = state.apiKey.trim()
        if (apiKey.isEmpty()) {
            PlatformToast.show(keyRequired)
            return
        }
        val target = if (isApi) TmdbTest.Api else TmdbTest.Image
        testing = target
        val base = if (isApi) state.apiBase else state.imageBase
        scope.launch {
            val client = TmdbApi.DefaultTmdbClient()
            val ok = runCatching {
                if (isApi) client.testApi(apiKey, base) else client.testImage(base)
            }.getOrDefault(false)
            PlatformToast.show(if (ok) (if (isApi) apiOk else imageOk) else (if (isApi) apiFail else imageFail))
            testing = TmdbTest.None
        }
    }

    val actions = ConfigTmdbActions(
        setEnabled = { value ->
            KV.put(KVKeys.TMDB_ENABLE, value)
            state = state.copy(enabled = value)
            TmdbPoster.notifyConfigChanged()
        },
        setPosterStyle = { style ->
            KV.put(KVKeys.TMDB_POSTER_STYLE, style.ordinal)
            state = state.copy(posterStyle = style)
            TmdbPoster.notifyConfigChanged()
        },
        setLogoEnabled = { value ->
            KV.put(KVKeys.TMDB_LOGO_ENABLED, value)
            state = state.copy(logoEnabled = value)
            TmdbPoster.notifyConfigChanged()
        },
        setImageQuality = { quality ->
            KV.put(KVKeys.TMDB_IMAGE_QUALITY, quality.ordinal)
            state = state.copy(imageQuality = quality)
            TmdbPoster.notifyConfigChanged()
        },
        setApiKey = { value ->
            KV.put(KVKeys.TMDB_API_KEY, value)
            state = state.copy(apiKey = value)
            TmdbPoster.notifyConfigChanged()
        },
        setApiBase = { value -> state = state.copy(apiBase = value, apiBaseError = false) },
        setImageBase = { value -> state = state.copy(imageBase = value, imageBaseError = false) },
        commitApiBase = { commitBase(state.apiBase, isApi = true) },
        commitImageBase = { commitBase(state.imageBase, isApi = false) },
        testApi = { test(isApi = true) },
        testImage = { test(isApi = false) },
    )

    ConfigTmdbScreen(
        state = state,
        actions = actions,
        testing = testing,
        modifier = Modifier.fillMaxSize(),
    )
}

private fun loadTmdbState(): ConfigTmdbState = ConfigTmdbState(
    enabled = KV.get(KVKeys.TMDB_ENABLE, false),
    posterStyle = TmdbPosterStyle.of(KV.get(KVKeys.TMDB_POSTER_STYLE, 0)),
    logoEnabled = KV.get(KVKeys.TMDB_LOGO_ENABLED, true),
    imageQuality = TmdbImageQuality.of(KV.get(KVKeys.TMDB_IMAGE_QUALITY, 0)),
    apiKey = KV.get(KVKeys.TMDB_API_KEY, ""),
    apiBase = KV.get(KVKeys.TMDB_API_BASE, ""),
    imageBase = KV.get(KVKeys.TMDB_IMAGE_BASE, ""),
)

@Composable
private fun DesktopLogSettings(onBack: () -> Unit) {
    // 返回按钮放在日志页自己的头部，不再依赖会随滚动折叠的共享顶栏
    DesktopLogPage(modifier = Modifier.fillMaxSize(), onBack = onBack)
}

