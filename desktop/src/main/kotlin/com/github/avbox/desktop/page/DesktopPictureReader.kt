package com.github.avbox.desktop.page

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.net.HttpClients
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO

private data class PictureBitmap(val image: ImageBitmap?, val failed: Boolean)

/**
 * 桌面图片阅读器：整页黑底、滚轮缩放（1~6 倍）、放大后可拖动，
 * 底部翻页/翻章，章节切换由详情页重新请求 `pics://` 列表。
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun DesktopPictureReader(
    title: String,
    chapterName: String,
    chapterIndex: Int,
    chapterCount: Int,
    images: List<String>,
    headers: Map<String, String>,
    loading: Boolean,
    error: String?,
    onClose: () -> Unit,
    onPrevChapter: () -> Unit,
    onNextChapter: () -> Unit,
) {
    var page by remember(images) { mutableIntStateOf(0) }
    var zoom by remember(images) { mutableFloatStateOf(1f) }
    var offset by remember(images) { mutableStateOf(Offset.Zero) }

    fun resetView() {
        zoom = 1f
        offset = Offset.Zero
    }

    LaunchedEffect(images) {
        page = page.coerceIn(0, (images.size - 1).coerceAtLeast(0))
    }

    val url = images.getOrNull(page)
    val loaded by produceState(PictureBitmap(null, false), url, headers) {
        value = if (url.isNullOrBlank()) {
            PictureBitmap(null, false)
        } else {
            withContext(Dispatchers.IO) { loadPicture(url, headers) }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPointerEvent(PointerEventType.Scroll) { event ->
                val delta = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                if (delta != 0f) {
                    zoom = (zoom - delta * 0.15f).coerceIn(1f, 6f)
                    if (zoom <= 1f) offset = Offset.Zero
                }
            }
            .pointerInput(zoom) {
                detectDragGestures { change, drag ->
                    change.consume()
                    if (zoom > 1f) offset += drag
                }
            },
    ) {
        when {
            loading -> CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center),
                color = Color.White,
            )

            images.isEmpty() -> Column(
                modifier = Modifier.align(Alignment.Center).padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = error ?: "没有图片内容",
                    color = Color(0xFFCCCCCC),
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                )
            }

            else -> {
                val bitmap = loaded.image
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = chapterName,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(
                                scaleX = zoom,
                                scaleY = zoom,
                                translationX = offset.x,
                                translationY = offset.y,
                            ),
                        contentScale = ContentScale.Fit,
                    )
                } else {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (loaded.failed) {
                            Text("图片加载失败", color = Color(0xFFCCCCCC))
                        } else {
                            CircularProgressIndicator(color = Color.White)
                        }
                    }
                }
            }
        }

        // 顶栏：标题 / 章节 / 关闭
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.55f))
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = title.ifBlank { "图片阅读" },
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = buildString {
                        append(chapterName.ifBlank { "第${chapterIndex + 1}话" })
                        if (chapterCount > 0) append(" · 第${chapterIndex + 1}/${chapterCount}话")
                    },
                    color = Color(0xFFB8B8B8),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(onClick = onClose) {
                Text("关闭", color = Color.White)
            }
        }

        // 底栏：页内翻页 + 跨章节切换
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.55f))
                .padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                enabled = !loading && (page > 0 || chapterIndex > 0),
                onClick = {
                    if (page > 0) {
                        page -= 1
                        resetView()
                    } else {
                        onPrevChapter()
                    }
                },
            ) {
                Text("上一页", color = Color.White)
            }
            Text(
                text = if (images.isEmpty()) "- / -" else "${page + 1} / ${images.size}",
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            TextButton(
                enabled = !loading && (page < images.lastIndex || chapterIndex < chapterCount - 1),
                onClick = {
                    if (page < images.lastIndex) {
                        page += 1
                        resetView()
                    } else {
                        onNextChapter()
                    }
                },
            ) {
                Text("下一页", color = Color.White)
            }
        }
    }
}

private fun loadPicture(url: String, headers: Map<String, String>): PictureBitmap {
    return runCatching {
        val request = Request.Builder().url(url).apply {
            headers.forEach { (key, value) -> header(key, value) }
        }.build()
        val client = HttpClients.defaultClient ?: OkHttpClient()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return PictureBitmap(null, true)
            val bytes = response.body.bytes()
            val image = ImageIO.read(ByteArrayInputStream(bytes)) ?: return PictureBitmap(null, true)
            PictureBitmap(image.toComposeImageBitmap(), false)
        }
    }.getOrElse {
        PictureBitmap(null, true)
    }
}
