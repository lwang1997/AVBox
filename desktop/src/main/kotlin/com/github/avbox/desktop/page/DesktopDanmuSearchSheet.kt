package com.github.avbox.desktop.page

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.avbox.desktop.danmaku.DesktopDanmaku
import com.github.avbox.osc.bean.DanmuSearchResult
import com.github.avbox.osc.ui.player.LocalPlayerSheetDismiss
import com.github.avbox.osc.ui.player.PlayerDialog
import com.github.avbox.osc.ui.player.SheetButton
import com.github.avbox.osc.ui.player.SheetInput
import com.github.avbox.osc.ui.player.SheetListRow
import com.github.avbox.osc.ui.player.SheetLoading
import com.github.avbox.osc.ui.player.SheetPanel
import com.github.avbox.osc.ui.player.playerDim
import com.github.avbox.osc.ui.player.playerTextSize
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.common_search
import com.github.avbox.ui.resources.danmu_search_empty
import com.github.avbox.ui.resources.danmu_search_hint
import com.github.avbox.ui.resources.toast_danmu_not_found
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * 桌面端在线弹幕手动搜索：输入片名 → 列出命中的剧集 → 选一条替换本集弹幕。
 * 搜索与加载都复用 [DesktopDanmaku]（自定义 API 或内置 /api/v2）。
 */
@Composable
fun DesktopDanmuSearchSheet(
    initialWord: String,
    onPick: (DanmuSearchResult) -> Unit,
    panelWidth: Dp,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var word by remember { mutableStateOf(initialWord) }
    var results by remember { mutableStateOf<List<DanmuSearchResult>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }

    fun search(raw: String) {
        val keyword = raw.trim()
        if (keyword.isEmpty() || loading) return
        loading = true
        searched = true
        results = emptyList()
        scope.launch {
            results = runCatching { DesktopDanmaku.searchOnline(keyword, "") }
                .getOrDefault(emptyList())
            loading = false
        }
    }

    LaunchedEffect(Unit) {
        if (initialWord.isNotBlank()) search(initialWord)
    }

    PlayerDialog(onDismiss = onDismiss) {
        // 必须在这里读取：LocalPlayerSheetDismiss 由 PlayerDialog 内部提供，
        // 在外层读取会拿到默认空实现，导致点选后弹层无法关闭。
        val dismiss = LocalPlayerSheetDismiss.current
        SheetPanel(
            width = panelWidth,
            modifier = Modifier.height(playerDim(520f)),
        ) {
            Spacer(Modifier.height(playerDim(30f)))
            Row(
                Modifier
                    .padding(horizontal = playerDim(30f))
                    .height(playerDim(50f)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SheetInput(
                    value = word,
                    onValueChange = { word = it },
                    hint = stringResource(Res.string.danmu_search_hint),
                    modifier = Modifier.weight(1f),
                    onSubmit = { search(word) },
                )
                Spacer(Modifier.width(playerDim(10f)))
                SheetButton(
                    text = stringResource(Res.string.common_search),
                    onClick = { search(word) },
                    contentPadding = playerDim(20f),
                )
            }
            Spacer(Modifier.height(playerDim(10f)))
            Box(
                Modifier
                    .weight(1f)
                    .padding(horizontal = playerDim(30f)),
            ) {
                when {
                    loading -> SheetLoading(
                        size = playerDim(50f),
                        modifier = Modifier.align(Alignment.Center),
                    )

                    results.isEmpty() -> Text(
                        text = stringResource(
                            if (searched) Res.string.toast_danmu_not_found else Res.string.danmu_search_empty,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = playerTextSize(20f),
                        modifier = Modifier.align(Alignment.Center),
                    )

                    else -> LazyColumn(Modifier.fillMaxSize()) {
                        itemsIndexed(results) { _, item ->
                            SheetListRow(text = item.name, onClick = {
                                dismiss()
                                onPick(item)
                            })
                        }
                    }
                }
            }
            Spacer(Modifier.height(playerDim(30f)))
        }
    }
}
