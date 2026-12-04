package com.github.avbox.desktop.page

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.github.avbox.desktop.data.DesktopSourceClient
import com.github.avbox.desktop.data.DesktopSourceClient.Outcome
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.SourceBean
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.net.URI

/**
 * 桌面端详情页：共享的 `:ui` 里没有无状态详情页（DetailScreen 仍绑 app 的 DetailViewModel），
 * 这里用桌面端最小的实现把「线路 → 剧集 → 播放地址」跑通，方便验证数据层。
 */
@Composable
fun DesktopDetailPage(
    client: DesktopSourceClient,
    source: SourceBean,
    videoId: String,
    fallbackTitle: String,
    onBack: () -> Unit,
    onPlay: (url: String, label: String, episodes: List<Pair<String, String>>, index: Int) -> Unit = { _, _, _, _ -> },
) {
    var video by remember(videoId) { mutableStateOf<Movie.Video?>(null) }
    var error by remember(videoId) { mutableStateOf<String?>(null) }
    var loading by remember(videoId) { mutableStateOf(true) }
    var lineIndex by remember(videoId) { mutableStateOf(0) }
    var selectedUrl by remember(videoId) { mutableStateOf<String?>(null) }
    var hint by remember(videoId) { mutableStateOf<String?>(null) }

    LaunchedEffect(source.key, videoId) {
        loading = true
        when (val outcome = client.detail(source, videoId)) {
            is Outcome.Ok -> video = outcome.value
            is Outcome.Err -> error = outcome.message
        }
        loading = false
    }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TextButton(onClick = onBack) { Text("← 返回") }
            Text(fallbackTitle, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            Text(
                (source.name ?: source.key).orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (loading) {
            Row(modifier = Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.Center) {
                CircularProgressIndicator(strokeWidth = 2.dp)
            }
            return@Column
        }
        val current = video
        if (current == null) {
            Text(
                "详情加载失败：" + (error ?: "无内容"),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 16.dp),
            )
            return@Column
        }

        Row(modifier = Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            val pic = current.pic
            if (!pic.isNullOrEmpty()) {
                AsyncImage(
                    model = pic,
                    contentDescription = null,
                    modifier = Modifier.width(150.dp).height(210.dp).clip(RoundedCornerShape(12.dp)),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                Text(current.name.orEmpty(), style = MaterialTheme.typography.headlineSmall)
                val meta = buildList {
                    if (current.year > 0) add(current.year.toString())
                    if (!current.area.isNullOrEmpty()) add(current.area.orEmpty())
                    if (!current.type.isNullOrEmpty()) add(current.type.orEmpty())
                    if (!current.note.isNullOrEmpty()) add("更新至 " + current.note.orEmpty())
                }.joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val director = current.director
                if (!director.isNullOrEmpty()) {
                    Text("导演：" + director, style = MaterialTheme.typography.bodySmall)
                }
                val actor = current.actor
                if (!actor.isNullOrEmpty()) {
                    Text("主演：" + actor, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                val desc = current.des
                if (!desc.isNullOrEmpty()) {
                    Text(desc, style = MaterialTheme.typography.bodyMedium, maxLines = 6, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        val lines = current.episodeLines()
        if (lines.isEmpty()) {
            Text(
                "该条目没有可播放线路",
                modifier = Modifier.padding(top = 20.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
            return@Column
        }

        Text("线路", modifier = Modifier.padding(top = 20.dp, bottom = 6.dp), style = MaterialTheme.typography.labelLarge)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(lines.size) { index ->
                FilterChip(
                    selected = index == lineIndex,
                    onClick = { lineIndex = index },
                    label = { Text(lines[index].first.ifEmpty { "线路" + (index + 1) }) },
                )
            }
        }

        val episodes = lines.getOrNull(lineIndex)?.second.orEmpty()
        Text(
            "剧集（" + episodes.size + "）",
            modifier = Modifier.padding(top = 16.dp, bottom = 6.dp),
            style = MaterialTheme.typography.labelLarge,
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(episodes.size) { index ->
                val (name, url) = episodes[index]
                OutlinedButton(onClick = {
                    selectedUrl = url
                    onPlay(url, fallbackTitle + "·" + name.ifEmpty { "第" + (index + 1) + "集" }, episodes, index)
                }) {
                    Text(name.ifEmpty { "第" + (index + 1) + "集" })
                }
            }
        }

        val url = selectedUrl
        if (!url.isNullOrEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(top = 20.dp),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("播放地址", style = MaterialTheme.typography.labelMedium)
                    Text(
                        url,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = {
                            runCatching {
                                Toolkit.getDefaultToolkit().systemClipboard
                                    .setContents(StringSelection(url), null)
                            }
                            hint = "已复制到剪贴板"
                        }) { Text("复制") }
                        OutlinedButton(onClick = {
                            val ok = runCatching { Desktop.getDesktop().browse(URI(url)) }.isSuccess
                            hint = if (ok) "已交给系统浏览器（也可点剧集直接用内置 mpv 播放）" else "无法打开：不是可浏览的 http 地址"
                        }) { Text("用浏览器打开") }
                    }
                    hint?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }

        Box(modifier = Modifier.fillMaxWidth().height(24.dp).background(MaterialTheme.colorScheme.surface))
    }
}
