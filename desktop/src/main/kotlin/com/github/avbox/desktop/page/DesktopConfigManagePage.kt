package com.github.avbox.desktop.page

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.avbox.desktop.data.DesktopConfigRepository
import com.github.avbox.osc.ui.components.AVBoxAlertDialog
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.components.CapsuleSegmentedButton
import com.github.avbox.osc.ui.components.LoadState
import com.github.avbox.osc.ui.components.LoadStateBox
import com.github.avbox.osc.ui.components.RowLeadingIcon
import com.github.avbox.osc.ui.components.SegmentOption
import com.github.avbox.osc.ui.components.SettingsSwitch
import com.github.avbox.osc.ui.components.TopBarActionBox
import com.github.avbox.osc.ui.components.glassSurface
import com.github.avbox.osc.ui.page.ManageActionIcon
import com.github.avbox.osc.ui.platform.PlatformBackHandler
import com.github.avbox.osc.ui.theme.cardContainer
import com.github.avbox.osc.util.ApiLineSignal
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.common_back
import com.github.avbox.ui.resources.common_cancel
import com.github.avbox.ui.resources.common_delete
import com.github.avbox.ui.resources.common_edit
import com.github.avbox.ui.resources.common_live
import com.github.avbox.ui.resources.common_save
import com.github.avbox.ui.resources.common_tmdb
import com.github.avbox.ui.resources.common_vod
import com.github.avbox.ui.resources.config_add_live_source
import com.github.avbox.ui.resources.config_add_subscribe
import com.github.avbox.ui.resources.config_edit_live_source
import com.github.avbox.ui.resources.config_edit_subscribe
import com.github.avbox.ui.resources.config_empty_live_source
import com.github.avbox.ui.resources.config_empty_subscribe
import com.github.avbox.ui.resources.config_live_source_hint
import com.github.avbox.ui.resources.config_field_name
import com.github.avbox.ui.resources.config_field_url
import com.github.avbox.ui.resources.config_pick_local
import com.github.avbox.ui.resources.ic_arrow_left
import com.github.avbox.ui.resources.ic_config_live
import com.github.avbox.ui.resources.ic_config_tmdb
import com.github.avbox.ui.resources.ic_config_vod
import com.github.avbox.ui.resources.ic_delete
import com.github.avbox.ui.resources.ic_edit
import com.github.avbox.ui.resources.ic_empty_record
import com.github.avbox.ui.resources.ic_file_choose
import com.github.avbox.ui.resources.ic_subscribe_add
import com.github.avbox.ui.resources.ic_subscribe_source
import com.github.avbox.ui.resources.settings_config_manage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

private enum class ConfigMode { Vod, Live, Tmdb }

/** 订阅条目（`名字\t链接`），与原版 `subscribe_list` 的存盘格式一致。 */
private data class SubscribeEntry(val name: String, val url: String)

private const val SUBSCRIBE_SPLIT = "\t"
private const val IMPORTING_HINT = "正在读取源…"

private fun parseSubscribe(value: String): SubscribeEntry {
    val index = value.indexOf(SUBSCRIBE_SPLIT)
    return if (index < 0) {
        val cleaned = value.filterNot { it.isISOControl() }.trim()
        SubscribeEntry(cleaned, cleaned)
    } else {
        SubscribeEntry(
            value.substring(0, index).filterNot { it.isISOControl() }.trim(),
            value.substring(index + SUBSCRIBE_SPLIT.length).filterNot { it.isISOControl() }.trim(),
        )
    }
}

private fun encodeSubscribe(entry: SubscribeEntry): String =
    entry.name.ifEmpty { entry.url } + SUBSCRIBE_SPLIT + entry.url

private fun loadSubscribeEntries(key: String): List<SubscribeEntry> =
    KV.get(key, ArrayList<String>()).map { parseSubscribe(it) }

private fun saveSubscribeEntries(key: String, entries: List<SubscribeEntry>): List<SubscribeEntry> {
    KV.put(key, ArrayList(entries.map { encodeSubscribe(it) }))
    return entries
}

private fun subscribeKeyOf(mode: ConfigMode): String =
    if (mode == ConfigMode.Live) KVKeys.LIVE_SUBSCRIBE_LIST else KVKeys.SUBSCRIBE_LIST

private fun activeUrlOf(mode: ConfigMode): String =
    KV.get(if (mode == ConfigMode.Live) KVKeys.LIVE_API_URL else KVKeys.API_URL, "")

/**
 * 桌面端「配置管理」：与原版 1.4.0 一致，只保留「点播 / TMDB」两段
 * （原版桌面 `ConfigManageScreen(showLive = false)`，直播配置只在手机端）。
 *
 * 点播订阅列表存 KV `subscribe_list`，当前生效地址仍是 `api_url`；
 * 换源时先 `switchTo` 再强制拉取配置，成功后通过 [ApiLineSignal] 通知首页重载。
 */
@Composable
fun DesktopConfigManagePage(
    repo: DesktopConfigRepository,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf(ConfigMode.Vod) }
    var vodItems by remember { mutableStateOf(loadSubscribeEntries(KVKeys.SUBSCRIBE_LIST)) }
    var liveItems by remember { mutableStateOf(loadSubscribeEntries(KVKeys.LIVE_SUBSCRIBE_LIST)) }
    var activeUrl by remember { mutableStateOf(KV.get(KVKeys.API_URL, "")) }
    var manageMode by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var editTarget by remember { mutableStateOf<SubscribeEntry?>(null) }
    var addOpen by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var panOpen by remember { mutableStateOf(false) }

    fun exitManage() {
        manageMode = false
        selected = emptySet()
    }

    fun itemsOf(target: ConfigMode): List<SubscribeEntry> =
        if (target == ConfigMode.Live) liveItems else vodItems

    fun applyEntries(next: List<SubscribeEntry>): List<SubscribeEntry> {
        saveSubscribeEntries(subscribeKeyOf(mode), next)
        if (mode == ConfigMode.Live) liveItems = next else vodItems = next
        return next
    }

    fun deleteSelected() {
        val urls = selected.map { parseSubscribe(it).url }
        if (urls.isEmpty()) return
        val removingActive = urls.contains(activeUrl)
        applyEntries(itemsOf(mode).filterNot { encodeSubscribe(it) in selected })
        exitManage()
        if (removingActive) {
            if (mode == ConfigMode.Live) {
                repo.switchLiveTo("")
                scope.launch { repo.loadLive(useCache = true) }
            } else {
                repo.switchTo("")
                ApiLineSignal.notifyChanged()
            }
            activeUrl = ""
        }
    }

    /** 切换独立直播源：写入 `live_api_url` 后强制重新拉取（json/m3u/txt/本地文件）。 */
    fun switchLive(entry: SubscribeEntry) {
        if (busy || entry.url.isEmpty()) return
        if (entry.url == activeUrl) return
        busy = true
        hint = IMPORTING_HINT
        scope.launch {
            val target = entry.url.trim()
            repo.switchLiveTo(target)
            repo.loadLive(useCache = false).fold(
                onSuccess = {
                    activeUrl = target
                    hint = if (repo.liveGroups().isEmpty()) "直播源解析为空，请检查内容格式" else ""
                },
                onFailure = {
                    hint = "直播源加载失败：" + (it.message ?: it.javaClass.simpleName)
                },
            )
            busy = false
        }
    }

    /** 切到某条订阅：远程走网络强拉，本地文件直接解析文本并写缓存。 */
    fun switchTo(entry: SubscribeEntry) {
        if (mode == ConfigMode.Live) {
            switchLive(entry)
            return
        }
        if (busy || entry.url.isEmpty()) return
        if (entry.url == activeUrl) return
        busy = true
        hint = IMPORTING_HINT
        scope.launch {
            val target = entry.url.trim()
            val result = if (target.startsWith("http://") || target.startsWith("https://")) {
                repo.switchTo(target)
                repo.load(useCache = false)
            } else {
                val file = File(target)
                if (file.isFile) {
                    val text = runCatching { file.readText() }.getOrElse { error ->
                        busy = false
                        hint = "读取本地配置失败：" + (error.message ?: error.javaClass.simpleName)
                        return@launch
                    }
                    repo.importLocal(target, text)
                } else {
                    repo.switchTo(target)
                    repo.load(useCache = false)
                }
            }
            result.fold(
                onSuccess = {
                    activeUrl = target
                    hint = ""
                    ApiLineSignal.notifyChanged()
                },
                onFailure = {
                    hint = "配置加载失败：" + (it.message ?: it.javaClass.simpleName)
                },
            )
            busy = false
        }
    }

    // 与上游一致：启动时把当前生效地址补进各自的订阅列表，避免列表为空看不到当前源。
    LaunchedEffect(Unit) {
        var changed = false
        listOf(ConfigMode.Vod, ConfigMode.Live).forEach { target ->
            val current = activeUrlOf(target).trim()
            if (current.isEmpty()) return@forEach
            val list = itemsOf(target)
            if (list.none { it.url == current }) {
                saveSubscribeEntries(subscribeKeyOf(target), list + SubscribeEntry(current, current))
                changed = true
            }
        }
        if (changed) {
            vodItems = loadSubscribeEntries(KVKeys.SUBSCRIBE_LIST)
            liveItems = loadSubscribeEntries(KVKeys.LIVE_SUBSCRIBE_LIST)
        }
    }

    // 切换分段时同步当前生效地址，并退出多选状态
    LaunchedEffect(mode) {
        activeUrl = activeUrlOf(mode)
        manageMode = false
        selected = emptySet()
        editTarget = null
        addOpen = false
    }

    // 提示浮层 5 秒后自动消失（原版 HINT_MILLIS）。
    LaunchedEffect(hint) {
        if (hint.isNotEmpty()) {
            delay(5000)
            hint = ""
        }
    }

    PlatformBackHandler(enabled = manageMode) { exitManage() }

    // 网盘登录：独立子页（内嵌 WebView 登录后把 Cookie 写进 jar 读取的文件）。
    if (panOpen) {
        DesktopPanLoginPage(onBack = { panOpen = false })
        return
    }

    val currentItems = itemsOf(mode)
    val canManage = manageMode && currentItems.isNotEmpty() && mode != ConfigMode.Tmdb

    AppTopBarScaffold(
        titleContent = {
            Text(
                text = stringResource(Res.string.settings_config_manage),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        navigationIcon = {
            TopBarActionBox(
                Res.drawable.ic_arrow_left,
                stringResource(Res.string.common_back),
                onClick = { if (manageMode) exitManage() else onBack() },
            )
        },
        actions = {
            AnimatedContent(
                targetState = canManage,
                transitionSpec = {
                    (fadeIn(animationSpec = spring(stiffness = Spring.StiffnessMedium)) +
                        scaleIn(initialScale = 0.8f, animationSpec = spring(stiffness = Spring.StiffnessMedium)))
                        .togetherWith(fadeOut(animationSpec = spring(stiffness = Spring.StiffnessMedium)))
                },
                label = "desktopConfigTopAction",
            ) { managing ->
                if (managing) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ManageActionIcon(
                            iconRes = Res.drawable.ic_edit,
                            contentDescription = stringResource(Res.string.common_edit),
                            enabled = selected.size == 1,
                            onClick = {
                                selected.firstOrNull()?.let { value ->
                                    editTarget = currentItems.firstOrNull { encodeSubscribe(it) == value }
                                }
                            },
                        )
                        ManageActionIcon(
                            iconRes = Res.drawable.ic_delete,
                            contentDescription = stringResource(Res.string.common_delete),
                            enabled = selected.isNotEmpty(),
                            onClick = { deleteSelected() },
                        )
                    }
                } else if (mode != ConfigMode.Tmdb) {
                    TopBarActionBox(
                        iconRes = Res.drawable.ic_subscribe_add,
                        contentDescription = stringResource(
                            if (mode == ConfigMode.Live) {
                                Res.string.config_add_live_source
                            } else {
                                Res.string.config_add_subscribe
                            },
                        ),
                        onClick = { addOpen = true },
                    )
                }
            }
        },
    ) { topPad, _ ->
        Column(modifier = Modifier.fillMaxSize()) {
            CapsuleSegmentedButton(
                options = listOf(
                    SegmentOption(
                        label = stringResource(Res.string.common_vod),
                        value = ConfigMode.Vod,
                        iconPainter = painterResource(Res.drawable.ic_config_vod),
                    ),
                    SegmentOption(
                        label = stringResource(Res.string.common_live),
                        value = ConfigMode.Live,
                        iconPainter = painterResource(Res.drawable.ic_config_live),
                    ),
                    SegmentOption(
                        label = stringResource(Res.string.common_tmdb),
                        value = ConfigMode.Tmdb,
                        iconPainter = painterResource(Res.drawable.ic_config_tmdb),
                    ),
                ),
                selectedValue = mode,
                onOptionSelected = {
                    mode = it
                    exitManage()
                    editTarget = null
                },
                containerColor = MaterialTheme.colorScheme.surfaceBright,
                stableShape = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = topPad + 8.dp),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = { panOpen = true }) { Text("网盘登录") }
            }
            AnimatedContent(
                targetState = mode,
                transitionSpec = {
                    val toRight = targetState.ordinal > initialState.ordinal
                    (
                        slideInHorizontally(spring(stiffness = Spring.StiffnessMedium)) { full ->
                            if (toRight) full / 4 else -full / 4
                        } + fadeIn(spring(stiffness = Spring.StiffnessMedium))
                        ).togetherWith(
                        slideOutHorizontally(spring(stiffness = Spring.StiffnessMedium)) { full ->
                            if (toRight) -full / 4 else full / 4
                        } + fadeOut(spring(stiffness = Spring.StiffnessMedium))
                    )
                },
                label = "desktopConfigSegment",
            ) { m ->
                if (m == ConfigMode.Tmdb) {
                    DesktopTmdbPane()
                } else if (currentItems.isEmpty()) {
                    LoadStateBox(
                        state = LoadState.Empty,
                        emptyText = stringResource(
                            if (m == ConfigMode.Live) {
                                Res.string.config_empty_live_source
                            } else {
                                Res.string.config_empty_subscribe
                            },
                        ),
                        errorText = "",
                        retryText = "",
                        emptyIconRes = Res.drawable.ic_empty_record,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    LazyColumn(
                        state = rememberLazyListState(),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 24.dp,
                            bottom = 8.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(currentItems, key = { "${it.name}#${it.url}" }) { entry ->
                            val inUse = entry.url == activeUrl
                            SubscribeCard(
                                item = entry,
                                active = inUse,
                                manageMode = manageMode,
                                selected = encodeSubscribe(entry) in selected,
                                onClick = {
                                    if (manageMode) {
                                        val value = encodeSubscribe(entry)
                                        selected = if (value in selected) selected - value else selected + value
                                    } else {
                                        switchTo(entry)
                                    }
                                },
                                onLongClick = {
                                    manageMode = true
                                    selected = setOf(encodeSubscribe(entry))
                                },
                                onCheckedChange = { checked -> if (checked) switchTo(entry) },
                            )
                        }
                    }
                }
            }
        }

        if (hint.isNotEmpty()) {
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(24.dp),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
            ) {
                Text(
                    text = hint,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        }
    }

    if (addOpen || editTarget != null) {
        val editing = editTarget
        AddSubscribeDialog(
            title = stringResource(
                when {
                    mode == ConfigMode.Live && editing != null -> Res.string.config_edit_live_source
                    mode == ConfigMode.Live -> Res.string.config_add_live_source
                    editing != null -> Res.string.config_edit_subscribe
                    else -> Res.string.config_add_subscribe
                },
            ),
            hint = if (mode == ConfigMode.Live) stringResource(Res.string.config_live_source_hint) else null,
            initialName = editing?.name.orEmpty(),
            initialUrl = editing?.url.orEmpty(),
            onDismiss = {
                addOpen = false
                editTarget = null
            },
            onSave = { name, url ->
                val target = url.trim()
                if (target.isNotEmpty()) {
                    val entry = SubscribeEntry(name.trim().ifEmpty { target }, target)
                    if (editing != null) {
                        applyEntries(renameEntry(currentItems, editing, entry))
                        val oldValue = encodeSubscribe(editing)
                        if (oldValue in selected) {
                            selected = selected - oldValue + encodeSubscribe(entry)
                        }
                        if (editing.url == activeUrl && target != activeUrl) switchTo(entry)
                    } else {
                        val existed = currentItems.any { it.url == target }
                        val next = applyEntries(
                            currentItems.filterNot { it.url == target } + entry,
                        )
                        if (!existed && next.size == 1) switchTo(entry)
                    }
                }
                addOpen = false
                editTarget = null
            },
            onPickFile = {
                pickLocalConfig()?.let { file ->
                    file.absolutePath to file.nameWithoutExtension
                }
            },
        )
    }

}

/** 重命名订阅：替换原 URL 那条，并去掉与新 URL 重复的其它条目。 */
private fun renameEntry(
    entries: List<SubscribeEntry>,
    original: SubscribeEntry,
    updated: SubscribeEntry,
): List<SubscribeEntry> {
    val list = entries.toMutableList()
    val index = list.indexOfFirst { it.url == original.url }
    if (index >= 0) list[index] = updated else if (list.none { it.url == updated.url }) list.add(updated)
    var seen = false
    list.removeAll { entry ->
        if (entry.url != updated.url) {
            false
        } else if (seen) {
            true
        } else {
            seen = true
            false
        }
    }
    return list
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SubscribeCard(
    item: SubscribeEntry,
    active: Boolean,
    manageMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onCheckedChange: (Boolean) -> Unit,
) {
    val shape = RoundedCornerShape(28.dp)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = MaterialTheme.colorScheme.cardContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RowLeadingIcon(Res.drawable.ic_subscribe_source, enabled = true)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = item.url,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(12.dp))
            AnimatedContent(
                targetState = manageMode,
                transitionSpec = {
                    (fadeIn(animationSpec = spring(stiffness = Spring.StiffnessMedium)) +
                        scaleIn(initialScale = 0.7f, animationSpec = spring(stiffness = Spring.StiffnessMedium)))
                        .togetherWith(fadeOut(animationSpec = spring(stiffness = Spring.StiffnessMedium)))
                },
                label = "desktopConfigRowControl",
            ) { managing ->
                if (managing) {
                    Checkbox(checked = selected, onCheckedChange = { onClick() })
                } else {
                    SettingsSwitch(checked = active, onCheckedChange = onCheckedChange)
                }
            }
        }
    }
}

@Composable
private fun AddSubscribeDialog(
    title: String,
    initialName: String,
    initialUrl: String,
    hint: String? = null,
    onDismiss: () -> Unit,
    onSave: (name: String, url: String) -> Unit,
    onPickFile: () -> Pair<String, String>?,
) {
    var name by remember { mutableStateOf(initialName) }
    var url by remember { mutableStateOf(initialUrl) }

    AVBoxAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = title, modifier = Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .glassSurface(CircleShape, MaterialTheme.colorScheme.surfaceBright)
                        .clickable {
                            onPickFile()?.let { (path, pickedName) ->
                                url = path
                                if (name.isBlank()) name = pickedName
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_file_choose),
                        contentDescription = stringResource(Res.string.config_pick_local),
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(stringResource(Res.string.config_field_name)) },
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(stringResource(Res.string.config_field_url)) },
                )
                if (!hint.isNullOrBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = hint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(name.trim(), url.trim()) },
                enabled = url.isNotBlank(),
            ) { Text(stringResource(Res.string.common_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.common_cancel)) }
        },
    )
}

/** AWT 文件选择器：只用来拿本地配置文件路径，读取与解析放在调用方。 */
private fun pickLocalConfig(): File? {
    val dialog = FileDialog(null as Frame?, "选择配置文件", FileDialog.LOAD)
    dialog.setFilenameFilter { _, name ->
        name.endsWith(".json", ignoreCase = true) || name.endsWith(".txt", ignoreCase = true) ||
            name.endsWith(".m3u", ignoreCase = true) || name.endsWith(".m3u8", ignoreCase = true)
    }
    dialog.file = "*.json"
    dialog.isVisible = true
    val picked = dialog.file ?: return null
    val dir = dialog.directory ?: return null
    return File(dir, picked)
}
