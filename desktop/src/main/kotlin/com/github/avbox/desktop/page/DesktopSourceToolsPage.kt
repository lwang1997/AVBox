package com.github.avbox.desktop.page

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.avbox.desktop.data.DesktopConfigRepository
import com.github.avbox.desktop.data.DesktopDebugAction
import com.github.avbox.desktop.data.DesktopDebugRequest
import com.github.avbox.desktop.data.DesktopDebugResult
import com.github.avbox.desktop.data.DesktopSiteHealth
import com.github.avbox.desktop.data.DesktopSourceClient
import com.github.avbox.desktop.data.DesktopSourceDebugger
import com.github.avbox.osc.bean.SiteHealth
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.components.SettingsCard
import com.github.avbox.osc.ui.components.SettingsCardPosition
import com.github.avbox.osc.ui.components.SettingsGroup
import com.github.avbox.osc.ui.components.TopBarActionBox
import com.github.avbox.osc.ui.platform.PlatformToast
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.common_back
import com.github.avbox.ui.resources.ic_arrow_left
import com.github.avbox.ui.resources.settings_source_tools_title
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * 桌面端「源工具」：单源调试 + 批量体检。
 *
 * 调试请求复用 [DesktopSourceClient.rawCall]（与生产同参数），结果与日志经
 * [DesktopSourceDebugger] 脱敏后展示；体检复用 [DesktopSiteHealth] 的低并发补查。
 */
@Composable
fun DesktopSourceToolsPage(
    repo: DesktopConfigRepository,
    client: DesktopSourceClient,
    onBack: () -> Unit,
) {
    var tab by remember { mutableIntStateOf(0) }
    var sources by remember { mutableStateOf(repo.sites()) }

    LaunchedEffect(Unit) {
        if (sources.isEmpty()) {
            repo.load(useCache = true)
            sources = repo.sites()
        }
    }

    AppTopBarScaffold(
        titleContent = {
            Text(
                text = stringResource(Res.string.settings_source_tools_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        navigationIcon = {
            TopBarActionBox(Res.drawable.ic_arrow_left, stringResource(Res.string.common_back), onBack)
        },
    ) { topPad, _ ->
        Column(Modifier.fillMaxSize().padding(top = topPad)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    label = { Text("单源调试") },
                )
                FilterChip(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    label = { Text("批量体检") },
                )
                if (sources.isEmpty()) {
                    Text(
                        text = "尚未加载站点配置",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
            HorizontalDivider()
            if (tab == 0) {
                DebugPanel(sources, client, Modifier.weight(1f))
            } else {
                HealthPanel(sources, client, Modifier.weight(1f))
            }
        }
    }
}

// ----------------------------------------------------------------------
// 单源调试
// ----------------------------------------------------------------------

private val ACTION_LABELS = listOf(
    DesktopDebugAction.LOAD to "加载",
    DesktopDebugAction.HOME to "首页",
    DesktopDebugAction.CATEGORY to "分类",
    DesktopDebugAction.SEARCH to "搜索",
    DesktopDebugAction.DETAIL to "详情",
    DesktopDebugAction.PLAY to "播放",
)

@Composable
private fun DebugPanel(
    sources: List<SourceBean>,
    client: DesktopSourceClient,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var filter by remember { mutableStateOf("") }
    var selectedKey by remember { mutableStateOf(sources.firstOrNull()?.key) }
    var action by remember { mutableStateOf(DesktopDebugAction.LOAD) }
    var tid by remember { mutableStateOf("") }
    var pageText by remember { mutableStateOf("1") }
    var keyText by remember { mutableStateOf("") }
    var idsText by remember { mutableStateOf("") }
    var flagText by remember { mutableStateOf("") }
    var idText by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<DesktopDebugResult?>(null) }
    var resultTab by remember { mutableIntStateOf(0) }
    var job by remember { mutableStateOf<Job?>(null) }

    val selected = sources.firstOrNull { it.key == selectedKey } ?: sources.firstOrNull()
    val visible = remember(sources, filter) {
        val query = filter.trim()
        if (query.isEmpty()) {
            sources
        } else {
            sources.filter {
                it.name.orEmpty().contains(query, ignoreCase = true) ||
                    it.key.orEmpty().contains(query, ignoreCase = true)
            }
        }
    }

    fun buildRequest(source: SourceBean): DesktopDebugRequest = DesktopDebugRequest(
        source = source,
        action = action,
        tid = tid.trim(),
        page = DesktopSourceDebugger.parsePage(pageText),
        key = keyText.trim(),
        ids = idsText.trim(),
        flag = flagText.trim(),
        id = idText.trim(),
    )

    Row(modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp)) {
        SourceList(
            sources = visible,
            selectedKey = selected?.key,
            filter = filter,
            onFilterChange = { filter = it },
            onSelect = {
                selectedKey = it.key
                result = null
            },
        )
        Column(
            Modifier.weight(1f).fillMaxHeight().padding(start = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val source = selected
            if (source == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "没有可用站点，请先在「配置管理」加载配置",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                return@Column
            }

            SourceInfoCard(source, client)
            ActionCard(
                action = action,
                onActionChange = { action = it; result = null },
                tid = tid,
                onTidChange = { tid = it },
                pageText = pageText,
                onPageChange = { pageText = it },
                keyText = keyText,
                onKeyChange = { keyText = it },
                idsText = idsText,
                onIdsChange = { idsText = it },
                flagText = flagText,
                onFlagChange = { flagText = it },
                idText = idText,
                onIdChange = { idText = it },
                running = running,
                onRun = {
                    job?.cancel()
                    running = true
                    result = null
                    val request = buildRequest(source)
                    job = scope.launch {
                        try {
                            result = DesktopSourceDebugger.execute(client, request)
                        } finally {
                            running = false
                        }
                    }
                },
                onCancel = {
                    job?.cancel()
                    running = false
                },
            )
            ResultCard(
                result = result,
                tab = resultTab,
                onTabChange = { resultTab = it },
                modifier = Modifier.weight(1f),
                onCopyText = { copyToClipboard(it) },
                onCopyReport = {
                    val current = result
                    if (current != null) {
                        copyToClipboard(DesktopSourceDebugger.buildReport(buildRequest(source), current))
                    }
                },
            )
        }
    }
}

@Composable
private fun SourceList(
    sources: List<SourceBean>,
    selectedKey: String?,
    filter: String,
    onFilterChange: (String) -> Unit,
    onSelect: (SourceBean) -> Unit,
) {
    Column(Modifier.width(260.dp).fillMaxHeight()) {
        OutlinedTextField(
            value = filter,
            onValueChange = onFilterChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("筛选站点") },
        )
        LazyColumn(
            Modifier.fillMaxSize().padding(top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items(sources) { bean ->
                val selected = bean.key == selectedKey
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                        )
                        .clickable { onSelect(bean) }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = bean.name.orEmpty().ifBlank { bean.key.orEmpty() },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (selected) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "type=" + bean.type + " · " + DesktopSourceDebugger.describeEngine(bean),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun SourceInfoCard(source: SourceBean, client: DesktopSourceClient) {
    SettingsGroup(title = "当前源") {
        SettingsCard(SettingsCardPosition.SINGLE) {
            Column(
                Modifier.fillMaxWidth().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = source.name.orEmpty() + " (" + source.key.orEmpty() + ")",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                InfoLine("引擎", DesktopSourceDebugger.describeEngine(source) + " · type=" + source.type)
                InfoLine(
                    "支持状态",
                    if (client.supports(source)) "可调试" else client.unsupportedReason(source),
                    if (client.supports(source)) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
                InfoLine("api", source.api.orEmpty())
                InfoLine("ext", source.ext.orEmpty())
                if (!source.jar.isNullOrBlank()) InfoLine("jar", source.jar.orEmpty())
            }
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String, color: Color = Color.Unspecified) {
    Row(Modifier.fillMaxWidth()) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(72.dp),
        )
        Text(
            text = value.ifBlank { "—" },
            style = MaterialTheme.typography.bodySmall,
            color = if (color == Color.Unspecified) MaterialTheme.colorScheme.onSurface else color,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ActionCard(
    action: DesktopDebugAction,
    onActionChange: (DesktopDebugAction) -> Unit,
    tid: String,
    onTidChange: (String) -> Unit,
    pageText: String,
    onPageChange: (String) -> Unit,
    keyText: String,
    onKeyChange: (String) -> Unit,
    idsText: String,
    onIdsChange: (String) -> Unit,
    flagText: String,
    onFlagChange: (String) -> Unit,
    idText: String,
    onIdChange: (String) -> Unit,
    running: Boolean,
    onRun: () -> Unit,
    onCancel: () -> Unit,
) {
    SettingsGroup(title = "动作与参数") {
        SettingsCard(SettingsCardPosition.SINGLE) {
            Column(
                Modifier.fillMaxWidth().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ACTION_LABELS.forEach { (value, label) ->
                        FilterChip(
                            selected = action == value,
                            onClick = { onActionChange(value) },
                            label = { Text(label) },
                        )
                    }
                }
                when (action) {
                    DesktopDebugAction.CATEGORY -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DebugField("分类 id (t)", tid, onTidChange, Modifier.weight(1f))
                        DebugField("页码", pageText, onPageChange, Modifier.width(110.dp))
                    }

                    DesktopDebugAction.SEARCH -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DebugField("关键词", keyText, onKeyChange, Modifier.weight(1f))
                        DebugField("页码", pageText, onPageChange, Modifier.width(110.dp))
                    }

                    DesktopDebugAction.DETAIL -> DebugField(
                        "影片 id（多个用逗号分隔）",
                        idsText,
                        onIdsChange,
                        Modifier.fillMaxWidth(),
                    )

                    DesktopDebugAction.PLAY -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DebugField("flag", flagText, onFlagChange, Modifier.width(140.dp))
                        DebugField("播放地址 / id", idText, onIdChange, Modifier.weight(1f))
                    }

                    DesktopDebugAction.LOAD, DesktopDebugAction.HOME -> Text(
                        text = if (action == DesktopDebugAction.LOAD) {
                            "不发请求，直接展示站点配置与引擎判定"
                        } else {
                            "请求首页分类（type=3 走 jar 的 homeContent）"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(onClick = onRun, enabled = !running) {
                        Text(if (running) "执行中…" else "执行")
                    }
                    if (running) {
                        TextButton(onClick = onCancel) { Text("取消") }
                    }
                    Text(
                        text = "单次超时 20s；结果已脱敏",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun ResultCard(
    result: DesktopDebugResult?,
    tab: Int,
    onTabChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    onCopyText: (String) -> Unit,
    onCopyReport: () -> Unit,
) {
    val tabs = listOf("原文", "摘要", "步骤", "日志")
    SettingsGroup(title = "结果", modifier = modifier) {
        SettingsCard(SettingsCardPosition.SINGLE) {
            Column(
                Modifier.fillMaxWidth().fillMaxHeight().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val current = result
                if (current == null) {
                    Text(
                        text = "尚未执行。选择站点与动作后点「执行」。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    return@Column
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = (if (current.ok) "成功" else "失败") + " · " + current.engine +
                            " · " + current.steps.sumOf { it.elapsedMs } + "ms",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (current.ok) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                    )
                    TextButton(onClick = onCopyReport) { Text("复制报告") }
                }
                current.error?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    tabs.forEachIndexed { index, label ->
                        FilterChip(
                            selected = tab == index,
                            onClick = { onTabChange(index) },
                            label = { Text(label) },
                        )
                    }
                }
                val full = when (tab) {
                    0 -> current.raw.orEmpty()
                    1 -> current.summary.orEmpty()
                    2 -> current.steps.joinToString("\n") { "${it.name} ${it.elapsedMs}ms ${it.detail}" }
                    else -> current.logExcerpt.orEmpty()
                }
                val preview = if (full.length > 200_000) {
                    full.take(200_000) + "\n…（已截断）"
                } else {
                    full
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .padding(8.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = preview.ifBlank { "（空）" },
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                TextButton(onClick = { onCopyText(full) }) { Text("复制当前页") }
            }
        }
    }
}

@Composable
private fun DebugField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = modifier,
        singleLine = true,
        label = { Text(label) },
    )
}

// ----------------------------------------------------------------------
// 批量体检
// ----------------------------------------------------------------------

@Composable
private fun HealthPanel(
    sources: List<SourceBean>,
    client: DesktopSourceClient,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val health by DesktopSiteHealth.results.collectAsState()
    val probing by DesktopSiteHealth.isProbing.collectAsState()

    Column(modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                enabled = !probing && sources.isNotEmpty(),
                onClick = {
                    DesktopSiteHealth.probe(
                        scope = scope,
                        sources = sources,
                        supports = client::supports,
                        force = true,
                        probe = { client.sorts(it) },
                    )
                },
            ) {
                Text(if (probing) "体检中…" else "开始体检")
            }
            Text(
                text = "对桌面端支持的站点并发发起首页请求，结果同步到站点健康（不影响播放）。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LazyColumn(
            Modifier.fillMaxSize().padding(top = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items(sources) { bean ->
                val state = health[bean.key]?.state ?: SiteHealth.State.UNKNOWN
                val latency = health[bean.key]?.latencyMs ?: 0L
                val supported = client.supports(bean)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = bean.name.orEmpty().ifBlank { bean.key.orEmpty() },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "type=" + bean.type + " · " + DesktopSourceDebugger.describeEngine(bean),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!supported) {
                        Text(
                            text = "桌面不支持",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Text(
                            text = healthLabel(state),
                            style = MaterialTheme.typography.labelMedium,
                            color = healthColor(state),
                        )
                        if (latency > 0) {
                            Text(
                                text = "  " + latency + "ms",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun healthLabel(state: SiteHealth.State): String = when (state) {
    SiteHealth.State.GOOD -> "良好"
    SiteHealth.State.SLOW -> "偏慢"
    SiteHealth.State.BAD -> "异常"
    SiteHealth.State.NO_LIST -> "无列表"
    SiteHealth.State.UNKNOWN -> "未检测"
}

@Composable
private fun healthColor(state: SiteHealth.State): Color = when (state) {
    SiteHealth.State.GOOD -> MaterialTheme.colorScheme.primary
    SiteHealth.State.SLOW -> Color(0xFFB26A00)
    SiteHealth.State.BAD -> MaterialTheme.colorScheme.error
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

private fun copyToClipboard(text: String) {
    if (text.isBlank()) return
    runCatching {
        java.awt.Toolkit.getDefaultToolkit().systemClipboard
            .setContents(java.awt.datatransfer.StringSelection(text), null)
    }.onFailure { PlatformToast.show("复制失败：" + (it.message ?: "未知错误")) }
}
